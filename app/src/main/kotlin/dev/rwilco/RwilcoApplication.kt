package dev.rwilco

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import dev.rwilco.alarm.isUserUnlocked
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.core.content.ContextCompat
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import dev.rwilco.data.ReminderRepository
import dev.rwilco.data.RwilcoDatabase
import dev.rwilco.cheer.CheerStore
import dev.rwilco.cheer.CheerWorker
import dev.rwilco.cheer.Cheering
import dev.rwilco.data.SettingsStore
import dev.rwilco.alarm.RearmWorker
import dev.rwilco.alarm.ReminderFiring
import dev.rwilco.alarm.ReminderScheduler
import android.app.AlarmManager
import android.os.Build
import dev.rwilco.widget.NextWidget
import dev.rwilco.shortcuts.PresetShortcuts
import dev.rwilco.geo.GeofenceStore
import dev.rwilco.geo.GeofenceManager
import dev.rwilco.geo.PlaceLogStore
import dev.rwilco.geo.PlaceWatchStore
import dev.rwilco.diag.Diag
import dev.rwilco.diag.DiagStore
import dev.rwilco.geo.PlaceWatcher
import dev.rwilco.geo.hasBackgroundLocation
import dev.rwilco.model.pulledEvidence
import dev.rwilco.notify.hasUsageAccess
import dev.rwilco.model.dayShape
import dev.rwilco.R
import dev.rwilco.model.AppSettings
import dev.rwilco.model.ContactKind
import dev.rwilco.model.contactsOutOfStep
import dev.rwilco.model.overdueRoutines
import dev.rwilco.notify.AlertNotifications
import dev.rwilco.notify.SoundStore
import dev.rwilco.update.UpdateCenter
import dev.rwilco.update.UpdateUiState
import dev.rwilco.update.UpdateWorker
import dev.rwilco.vault.GitHubVault
import dev.rwilco.vault.VaultBackup
import dev.rwilco.vault.VaultNotifications
import dev.rwilco.vault.VaultStore
import dev.rwilco.vault.VaultWorker
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import dev.rwilco.system.SystemZoneClock
import java.time.Clock
import dev.rwilco.notify.hasNotificationPolicyAccess

/** Process-wide dependency container (manual DI — no frameworks). */
class RwilcoApplication : Application() {

    /** Its zone is read live: a phone that changes zones re-arms in the new one (SystemZoneClock). */
    val clock: Clock = SystemZoneClock()
    /**
     * Every background job in the app runs here. The handler is what stands between one throw
     * in one collector and the process dying with every alarm-side promise in it: logged, the
     * job that failed is gone and the rest carry on.
     */
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, t -> Log.e(TAG, "background work failed", t) },
    )

    var repository: ReminderRepository by Built()
        private set
    var settingsStore: SettingsStore by Built()
        private set
    var scheduler: ReminderScheduler by Built()
        private set
    var firing: ReminderFiring by Built()
        private set
    var geofences: GeofenceManager by Built()
        private set
    var placeWatcher: PlaceWatcher by Built()
        private set

    /** The safety net's words held back while a card about their reminder is showing ([NetHolds]). */
    var netHolds: dev.rwilco.alarm.NetHolds by Built()
        private set

    /** What the place watch did and why, for the log behind the button in Settings. */
    var placeLog: PlaceLogStore by Built()
        private set

    /** Which circles the phone is inside, as the watch last saw it: what Home's rule marks read. */
    var placeWatch: PlaceWatchStore by Built()
        private set

    /** The encrypted backup's own memory: credentials, key, cursors. Off by default. */
    var vaultStore: VaultStore by Built()
        private set

    /** Gemini's key and switch, for dictation's fallback (0.178.0): a file of their own, like the vault's. */
    var geminiStore: dev.rwilco.voice.GeminiStore by Built()
        private set

    /** What the app did and why, for the report somebody pastes into a conversation. */
    var diagStore: DiagStore by Built()
        private set

    /** Null until the first read lands; the activity paints the window ground until then. */
    var settings: StateFlow<AppSettings?> by Built()
        private set

    /** Where Home's line of encouragement and the silent word come from (0.151.0). */
    var cheering: Cheering by Built()
        private set

    override fun onCreate() {
        super.onCreate()
        // An update that arrived while Rwilco was on screen waits for it to be left (0.215.0):
        // installing replaces the app, and it goes in without asking.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                if (UpdateCenter.state.value is UpdateUiState.Waiting) UpdateWorker.installOnLeaving(this@RwilcoApplication)
            }
        })
        // **Before the first unlock nothing here can be built** (0.172.0). After a reboot the
        // database, the settings and every other store live in storage the phone has not
        // decrypted yet, and the process can be started by the one thing that runs then — the
        // locked-boot alarms ([dev.rwilco.alarm.LockedBootReceiver]), which use none of it. So
        // the building waits for the unlock, and anything that asks for a dependency first
        // builds it ([Built]).
        if (!isUserUnlocked()) {
            Log.i(TAG, "started before the first unlock; building waits for it")
            waitForUnlock()
            return
        }
        ensureInitialized()
    }

    /**
     * Builds the dependencies and starts the background work, once. Safe from any thread and any
     * door; refuses — loudly — before the first unlock, because a half-built container that
     * believed itself ready would stay half-built until the process died.
     */
    fun ensureInitialized() {
        if (ready) return
        synchronized(this) {
            if (ready) return
            // The monitor is re-entrant, so a dependency [build] reads before assigning it would
            // come back here and build again, for ever: an ordering mistake, said as one.
            check(!building) { "a dependency was read before build() assigned it" }
            check(isUserUnlocked()) { "the app's storage cannot be read before the first unlock" }
            building = true
            try {
                build()
            } finally {
                building = false
            }
            // Before the work starts and not after it: the work reads these through [Built], and
            // a read that found the container not ready would come back here and wait for itself.
            ready = true
            start()
        }
    }

    @Volatile
    private var ready = false

    /** Only ever read and written under the monitor of [ensureInitialized]. */
    private var building = false

    /**
     * Built when the phone is first unlocked. A system broadcast, so a receiver nothing else can
     * reach still hears it; and checked again after registering, because an unlock landing
     * between the check in [onCreate] and here would otherwise never be heard at all.
     */
    private fun waitForUnlock() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                runCatching { unregisterReceiver(this) }
                ensureInitialized()
            }
        }
        ContextCompat.registerReceiver(this, receiver, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
        if (isUserUnlocked()) {
            runCatching { unregisterReceiver(receiver) }
            ensureInitialized()
        }
    }

    private fun build() {
        settingsStore = SettingsStore(this)
        val database = RwilcoDatabase.get(this)
        repository = ReminderRepository(database.reminders(), clock, database.events())
        settings = settingsStore.settings
            .map<AppSettings, AppSettings?> { it }
            .stateIn(appScope, SharingStarted.Eagerly, null)
        netHolds = dev.rwilco.alarm.NetHolds(this)
        scheduler = ReminderScheduler(this, repository, settingsStore, clock, netHolds)
        placeWatch = PlaceWatchStore(this)
        firing = ReminderFiring(this, repository, settingsStore, scheduler, placeWatch, clock, netHolds)
        geofences = GeofenceManager(this, repository, GeofenceStore(this))
        placeLog = PlaceLogStore(this)
        placeWatcher = PlaceWatcher(this, repository, firing, placeWatch, placeLog, settingsStore, clock)
        vaultStore = VaultStore(this)
        geminiStore = dev.rwilco.voice.GeminiStore(this)
        diagStore = DiagStore(this)
        cheering = Cheering(repository, settingsStore, CheerStore(this), clock)
    }

    private fun start() {
        Diag.install(diagStore, appScope, clock)
        // With the chosen tone and rhythm, once they are known: the channels of any other are
        // swept away by ensureChannels, so making them with the defaults first would delete the
        // chosen ones on every start and remake them at the next ring. A ring before the
        // settings arrive makes its own (see post).
        appScope.launch {
            // And again whenever the tone or the rhythm changes: the channels are made from
            // them, and the ones the new pair does not ring are swept there. Without this the
            // old tone's channels stood until the next process start — and a card going out
            // makes only the one channel it needs (see AlertNotifications.post), on purpose.
            settings.filterNotNull()
                .map { Triple(it.vibration, it.alertSound, it.insistentSound) }
                .distinctUntilChanged()
                .collect { (vibration, alert, insistent) ->
                    runCatching { AlertNotifications.ensureChannels(this@RwilcoApplication, vibration, alert, insistent) }
                        .onFailure { Log.e(TAG, "could not make the alert channels", it) }
                }
        }

        // The periodic checks only. The one-off check at launch is MainActivity's, because "the
        // app was started" is not "somebody opened the app": the place watch's own alarm starts
        // this process every few minutes to an hour, and each of those used to enqueue a trip
        // to GitHub for a version.json that had not changed since the last one.
        // Kept from throwing: a throw here comes after [ready], and would leave every collector
        // below unlaunched for the life of the process. A process started before the first unlock
        // gets WorkManager's provider only at the unlock, so this is the one call here with a way
        // to fail — and the periodic work it books outlives the process, already booked by the last.
        runCatching { RearmWorker.schedule(this) }.onFailure { Log.e(TAG, "could not book the six-hourly re-arm", it) }
        grants = Grants.read(this)

        // One pass at launch that also speaks up about anything the phone slept through, then a
        // re-arm whenever what to fire changes.
        appScope.launch {
            runCatching {
                firing.rearmAndCatchUp()
                geofences.sync()
                placeWatcher.sync()
                repository.sweepOldDone()
                // And the shade's own leftover: a summary line standing over a bundle with
                // nothing in it. See AlertNotifications.sweepSummary.
                AlertNotifications.sweepSummary(this@RwilcoApplication)
                // A chosen tone that has stopped being playable goes back to the phone's own
                // alarm here rather than at the ring; see settleSounds.
                settleSounds()
            }.onFailure { Log.e(TAG, "the launch re-arm failed", it) }
        }
        appScope.launch {
            repository.open
                // Only the parts scheduling depends on. Without this the armed moment written
                // back to each row would come round as a change and arm it all over again.
                .map { reminders -> reminders.map(ReminderScheduler::schedulingKey) }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    // One bad pass must not end the collector: it is the only thing that arms a
                    // reminder somebody has just saved.
                    runCatching {
                        scheduler.rearmAll()
                        geofences.sync()
                        placeWatcher.sync()
                    }.onFailure { Log.e(TAG, "re-arm after a change failed", it) }
                }
        }
        appScope.launch {
            // **A contact follows Settings** (`Contacts.kt`): change the months there and every
            // contact not changed by hand is carried into step — the ones already written, not
            // only the next. Into the rows, where everything that reads a routine's span already
            // looks, and one column at a time, so a ring written in between is not put back. The
            // write re-emits the list, which is then in step and filtered out: no loop.
            combine(
                repository.open,
                settingsStore.settings.map { it.workContacts to it.personalContacts }.distinctUntilChanged(),
            ) { open, (work, personal) ->
                contactsOutOfStep(open) { kind -> if (kind == ContactKind.WORK) work else personal }
            }
                .filter { it.isNotEmpty() }
                .collect { stale ->
                    runCatching { repository.followSettingsCadence(stale) }
                        .onFailure { Log.e(TAG, "could not carry the contact cadences into step", it) }
                }
        }
        appScope.launch {
            // Everything the settings hold that decides when something rings: the hour a
            // date-only reminder goes off at, the one "el día siguiente" means, the hours
            // somebody is up — which is the window every "al azar durante el día" is drawn
            // from, so moving a bedtime moves real armed moments — and the safety net's
            // numbers, which are an alarm too. A scheduling input changed without a re-arm is
            // one that only takes effect at the next reboot.
            settingsStore.settings
                .map(ReminderScheduler::settingsKey)
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    runCatching { scheduler.rearmAll() }.onFailure { Log.e(TAG, "re-arm after a settings change failed", it) }
                    // The watch's gates are computed from the same inputs (`watchedCircles`), and
                    // a watch asleep on an alarm set for the old gate re-plans only when it fires.
                    runCatching { placeWatcher.sync() }.onFailure { Log.e(TAG, "place watch sync after a settings change failed", it) }
                }
        }
        appScope.launch {
            // The backup runs while it is on, at the cadence it was given, counted from the last
            // one that worked. Turning it off cancels what was booked; changing the cadence or
            // the wifi rule re-books it (replace), and a plain launch leaves a booking — or a
            // retry in flight — exactly where it is.
            vaultStore.state
                .distinctUntilChangedBy { Triple(it.enabled, it.cadence, it.wifiOnly) }
                .collectIndexed { index, state ->
                    // The first pass is the process starting: leave a booking, or a retry in
                    // flight, where it is. Every pass after it is somebody having changed the
                    // rule, which re-books.
                    if (state.enabled) VaultWorker.schedule(this@RwilcoApplication, state, replace = index > 0)
                    else VaultWorker.cancel(this@RwilcoApplication)
                }
        }
        appScope.launch {
            // The widget says what Home says first, so it is redrawn whenever that can have
            // changed: a reminder written, dealt with, rung, or a setting that moves a moment.
            // The words too (0.68.0): the scheduling key is deliberately about moments, and the
            // widget's whole job is the words and when — a typo fixed sat on the home screen
            // until the next moment moved.
            combine(repository.open, settingsStore.settings.map(ReminderScheduler::settingsKey)) { open, key -> open.map { ReminderScheduler.schedulingKey(it) to it.text } to key }
                .distinctUntilChanged()
                .collect { NextWidget.refresh(this@RwilcoApplication) }
        }
        appScope.launch {
            // What the launcher icon holds: the overdue routines first, then the pinned presets
            // (see PresetShortcuts). Republished only when what a shortcut is made of changes —
            // a routine falling due or being done, a pin, a name, a colour — not on every use
            // counted. A routine's own span running out reaches this through the row the ring
            // writes; a phone that never rings it republishes at the next process start.
            combine(repository.open, settingsStore.settings.filterNotNull()) { open, settings ->
                val overdue = overdueRoutines(open, clock.instant(), clock.zone, settings.dayStart)
                    .map { PresetShortcuts.RoutineFace(it.id, it.text) }
                overdue to PresetShortcuts.facesOf(settings.presets)
            }
                .distinctUntilChanged()
                .collect { (routines, faces) ->
                    runCatching {
                        PresetShortcuts.publish(this@RwilcoApplication, routines, faces) { words ->
                            getString(R.string.routines_question, words)
                        }
                    }.onFailure { Log.w(TAG, "could not publish shortcuts", it) }
                }
        }
        appScope.launch {
            // The update check follows the same rule the person set for it: on any connection,
            // or only where the data is not being paid for by the megabyte.
            settingsStore.settings
                .map { it.updatesWifiOnly }
                .distinctUntilChanged()
                .collect { wifiOnly -> UpdateWorker.schedule(this@RwilcoApplication, wifiOnly) }
        }
        appScope.launch {
            // Evidence that costs something to watch is watched only while a routine asks for it
            // (0.220.0, the owner's "no pierdas de vista la batería"): the hourly read of apps and
            // calls is booked while some active routine has one and cancelled when none has, and
            // the activity transitions are registered for exactly the kinds asked for.
            // And since 0.224.0 (the battery audit): the hourly read only while the phone will
            // answer it — usage access for an app, the call log for a call — and the Bluetooth
            // receiver enabled only while some routine names a device; enabled, it wakes the app
            // for every earbud and watch that connects.
            repository.open
                .combine(evidenceGrants) { reminders, _ -> dev.rwilco.evidence.EvidenceNeeds.of(this@RwilcoApplication, reminders) }
                .distinctUntilChanged()
                .collect { needs ->
                    runCatching {
                        if (needs.pulled) dev.rwilco.evidence.EvidenceWorker.schedule(this@RwilcoApplication)
                        else dev.rwilco.evidence.EvidenceWorker.cancel(this@RwilcoApplication)
                        dev.rwilco.evidence.ActivityWatch.sync(this@RwilcoApplication, needs.kinds)
                        dev.rwilco.evidence.EvidenceNeeds.listenToBluetooth(this@RwilcoApplication, needs.bluetooth)
                    }.onFailure { Log.e(TAG, "evidence watch sync failed", it) }
                }
        }
        appScope.launch {
            // The silent word every two or three days: booked while the switch is on (a booking
            // already there is kept, so a launch does not push it away), and gone when it is off.
            settingsStore.settings
                .map { it.cheerNotifications }
                .distinctUntilChanged()
                .collect { on -> if (on) CheerWorker.start(this@RwilcoApplication, clock) else CheerWorker.cancel(this@RwilcoApplication) }
        }
    }

    /** One backup run, wired to this process; [VaultWorker] and the Backup screen make them. */
    fun vaultBackup(): VaultBackup = VaultBackup(
        store = vaultStore,
        rows = repository::allRows,
        events = repository::allEvents,
        settingsJson = settingsStore::rawJson,
        settingsLostAt = settingsStore::lostAt,
        transportFor = { state -> GitHubVault(state.owner, state.repo, state.pat, userAgent = USER_AGENT) },
        clock = clock,
        appVersionCode = BuildConfig.VERSION_CODE,
        dbVersion = RwilcoDatabase.VERSION,
        onAttention = { VaultNotifications.notifyAttention(this, it) },
        onResolved = { VaultNotifications.cancel(this) },
        onStale = { since -> VaultNotifications.notifyStale(this, since) },
        log = { Log.i("RwilcoVault", it) },
    )

    /**
     * The two chosen tones, settled: one of our own copies is kept, somebody else's is adopted
     * while it can still be read, and one that cannot be read at all goes back to the phone's
     * own alarm. Then the copies nothing points at are dropped.
     *
     * At launch and after a restore, which are the two moments a stored sound can have stopped
     * being true — a vault from another phone names files that were never on this one. Written
     * back only when something actually changed: a settings write re-encodes the whole blob, and
     * one restored from a newer build carries fields this one has no words for.
     */
    suspend fun settleSounds() {
        val current = runCatching { settings.filterNotNull().first() }.getOrNull() ?: return
        val settled = SoundStore.settle(this, current)
        if (settled != current) {
            Log.i(TAG, "a chosen sound had stopped being playable; settling it")
            settingsStore.update { SoundStore.settle(this, it) }
        }
        // Not while settings that would not read are kept aside: the defaults standing in for
        // them point at no tone of their own, and the sweep would take the copies with it.
        if (!settingsStore.sweepHeld(clock.instant())) SoundStore.sweep(this, settled)
    }

    /**
     * A dependency [ensureInitialized] builds. Asked for before that has run — a component that
     * starts right after the first unlock, ahead of the broadcast saying so — it runs it; asked
     * for from another thread while it is running, it waits for it. [build] itself may read what
     * it has already assigned, and nothing else (see the check in [ensureInitialized]).
     */
    private class Built<T : Any> : ReadWriteProperty<RwilcoApplication, T> {
        @Volatile
        private var value: T? = null

        override fun getValue(thisRef: RwilcoApplication, property: KProperty<*>): T =
            value ?: run {
                thisRef.ensureInitialized()
                value ?: error("${property.name} was not built")
            }

        override fun setValue(thisRef: RwilcoApplication, property: KProperty<*>, value: T) {
            this.value = value
        }
    }

    companion object {
        private const val TAG = "RwilcoApp"
        private const val CATCH_UP_GUARD_MS = 5 * 60 * 1000L

        /** What GitHub sees in the header; a name it asks every client for. */
        const val USER_AGENT = "rwilco/${BuildConfig.VERSION_CODE}"
    }

    /**
     * The two grants the firing depends on, as they stood the last time anybody looked. Both
     * are given by hand in system settings, and the app is still running when the person comes
     * back from there — so nothing restarts, nothing re-arms, and until the six-hourly worker
     * came round a place reminder written before the grant was one the phone was not watching.
     */
    @Volatile
    private var grants: Grants = Grants(background = false, exact = false)

    /**
     * Somebody is back in front of the app: say what was missed while it was away, at most once
     * every few minutes. The launch pass and the six-hourly net are the other two doors; this is
     * the one that answers "I opened the app right after the timer should have gone off".
     */
    fun catchUpIfStale() {
        val now = android.os.SystemClock.elapsedRealtime()
        val last = lastCatchUpMs.get()
        if (last != 0L && now - last < CATCH_UP_GUARD_MS) return
        if (!lastCatchUpMs.compareAndSet(last, now)) return
        appScope.launch {
            runCatching { firing.rearmAndCatchUp() }.onFailure { Log.e(TAG, "the resume catch-up failed", it) }
            // And the watch's own chain, which is a separate thing that can stop. Every link is
            // set by the look before it, so an `AlarmManager` that refused one (`scheduleAt`)
            // leaves no link at all — and `recover()`, the one thing that puts a new one, is
            // only ever called by `PlaceCheckReceiver`, which is to say by the alarm that was
            // never set. Until now that made the six-hourly worker the whole recovery. It is a
            // no-op whenever a look is genuinely still coming, and the door is already rate
            // limited to once every few minutes, so it costs nothing to ask here.
            runCatching { placeWatcher.recoverIfStalled() }.onFailure { Log.e(TAG, "could not recover the place watch", it) }
            // And the fences, which location switched off takes away and nothing put back until
            // the six-hourly worker (0.172.0). Free when they are in.
            runCatching { geofences.syncIfLost() }.onFailure { Log.e(TAG, "could not put the fences back", it) }
        }
    }

    private val lastCatchUpMs = java.util.concurrent.atomic.AtomicLong(0)

    /** Bumped when usage access or the call log changes, so the evidence collector looks again. */
    private val evidenceGrants = kotlinx.coroutines.flow.MutableStateFlow(false to false)

    /**
     * Somebody is back in front of the app: if a grant changed while they were away, arm what
     * it unlocks. Cheap when nothing changed, which is every other time.
     */
    fun resyncIfGrantsChanged() {
        val now = Grants.read(this)
        val before = grants
        if (now == before) return
        grants = now
        appScope.launch {
            if (now.exact != before.exact) scheduler.rearmAll()
            if (now.background != before.background) {
                geofences.sync()
                placeWatcher.sync()
            }
            // The channels that cross total silence carry the grant in their id, so the ones
            // the grant allows exist the moment it is given rather than at the next ring.
            // Usage access or the call log given or taken away: the hourly read follows (0.224.0).
            if (now.evidence != before.evidence) evidenceGrants.value = now.evidence
            if (now.policyAccess != before.policyAccess) {
                val current = settings.value ?: AppSettings()
                AlertNotifications.ensureChannels(this@RwilcoApplication, current.vibration, current.alertSound, current.insistentSound)
            }
        }
    }

    private data class Grants(
        val background: Boolean,
        val exact: Boolean,
        val policyAccess: Boolean = false,
        /** What the evidence read after the fact needs (0.224.0): usage access and the call log. */
        val evidence: Pair<Boolean, Boolean> = false to false,
    ) {
        companion object {
            fun read(context: android.content.Context): Grants {
                val alarms = context.getSystemService(AlarmManager::class.java)
                val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms?.canScheduleExactAlarms() == true
                return Grants(
                    background = context.hasBackgroundLocation(),
                    exact = exact,
                    policyAccess = context.hasNotificationPolicyAccess(),
                    evidence = context.hasUsageAccess() to (
                        androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALL_LOG) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                        ),
                )
            }
        }
    }
}
