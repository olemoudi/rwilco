package dev.rwilco.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.rule.GrantPermissionRule
import dev.rwilco.BuildConfig
import dev.rwilco.MainActivity
import dev.rwilco.R
import dev.rwilco.RwilcoApplication
import dev.rwilco.model.ThemeMode
import dev.rwilco.model.Trigger
import dev.rwilco.model.TriggerRule
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalTime
import java.util.Base64

/**
 * The door a `rwilco://new` link comes in by (0.225.0): the manifest has to claim it, and what it
 * opens is the editor with the reminder written in — **and nothing saved** until Guardar. What a
 * payload reads as is the JVM's business (`ReminderLinksTest`); this is the part only a phone can
 * say: that Android hands the link to the app, and the app lands it on the form.
 */
@RunWith(AndroidJUnit4::class)
class LinkIntentTest {

    @get:Rule(order = 0)
    val notifications: GrantPermissionRule = GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)

    @get:Rule(order = 1)
    val rule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as RwilcoApplication
    private val words = "Regar las plantas (enlace)"

    private fun link(json: String) = "rwilco://new?r=" + Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())

    private fun open(link: String) {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(link))
        // What a browser or another app would send, with no component: the manifest has to claim it.
        val claimed = context.packageManager.queryIntentActivities(Intent(view).setPackage(context.packageName), 0)
        check(claimed.any { it.activityInfo.name == MainActivity::class.java.name }) { "nothing claims $link: $claimed" }
        // Started, not launched through ActivityScenario: the app swaps the activity's intent once
        // it has taken the link (onDestinationConsumed), and a scenario then no longer knows the
        // activity it started as its own — it waits for it and tears it down mid-flight.
        context.startActivity(view.setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    /** Closed the way Back closes it: a link taken must leave an activity that can still be destroyed. */
    private fun finishAll() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (stage in listOf(Stage.RESUMED, Stage.PAUSED, Stage.STOPPED)) {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).forEach { it.finish() }
            }
        }
        instrumentation.waitForIdleSync()
    }

    private fun shown(text: String) = rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Before
    fun nothingYet() = runBlocking {
        app.repository.replaceAll(emptyList())
        app.settingsStore.update { it.copy(lastSeenVersionCode = BuildConfig.VERSION_CODE, theme = ThemeMode.DARK) }
    }

    @After
    fun clean() = runBlocking {
        finishAll()
        app.repository.replaceAll(emptyList())
    }

    @Test
    fun aLinkOpensTheFilledInFormAndWritesNothingUntilSave() {
        open(link("""{"v":1,"text":"$words","tags":["enlace"],"rules":[{"trigger":{"type":"time_of_day","time":"21:00"}}]}"""))
        rule.waitUntil(timeoutMillis = 15_000) { shown(context.getString(R.string.editor_title_new)) && shown(words) }
        check(runBlocking { app.repository.allNow() }.none { it.text == words }) { "a link must not write anything by itself" }

        rule.onAllNodesWithText(context.getString(R.string.common_save), useUnmergedTree = true).onFirst().performClick()
        rule.waitUntil(timeoutMillis = 15_000) { runBlocking { app.repository.allNow() }.any { it.text == words } }
        val saved = runBlocking { app.repository.allNow() }.single { it.text == words }
        check(saved.tags == listOf("enlace")) { "tags: ${saved.tags}" }
        check(saved.rules == listOf(TriggerRule(Trigger.TimeOfDay(LocalTime.of(21, 0))))) { "rules: ${saved.rules}" }
    }

    @Test
    fun aLinkWithNoReminderInItSaysSoAndOpensNothing() {
        open("rwilco://new?r=not-a-reminder!")
        rule.waitUntil(timeoutMillis = 15_000) { shown(context.getString(R.string.link_unreadable)) }
        check(!shown(context.getString(R.string.editor_title_new))) { "an unreadable link opened the editor" }
    }
}
