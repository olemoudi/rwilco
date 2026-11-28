package dev.rwilco.ui

import kotlinx.serialization.Serializable

/** Type-safe destinations. Sheets, the place picker and the alert preview are state, not routes. */
object Routes {
    @Serializable
    data object Home

    /**
     * The editor, wearing one of four hats. No ids at all is a blank reminder;
     * [reminderId] edits one that exists; [fromPresetId] starts a new reminder with a preset's
     * shape; [cloneOfId] starts one with another reminder's shape and no words;
     * [editPresetId] edits the preset itself.
     */
    @Serializable
    data class Editor(
        val reminderId: String? = null,
        val fromPresetId: String? = null,
        /** A new reminder shaped like this one, waiting for its own words. */
        val cloneOfId: String? = null,
        val editPresetId: String? = null,
        /** A blank form that starts as a preset: the way in from "add a preset button". */
        val newPreset: Boolean = false,
        /**
         * Words a new reminder starts with: a line shared from another app. With [reminderId], the
         * words put on that reminder's form instead (0.190.1): a dictated fix of it, finished by hand.
         */
        val sharedText: String? = null,
        /** A blank form that starts as a routine (see `Routines.kt`): the way in from the routines screen. */
        val routine: Boolean = false,
        /**
         * A blank form that starts as a **contact** of this kind (see `Contacts.kt`), by name.
         * The enum's name rather than the enum: a String needs no NavType, the way `sharedText`
         * already does not.
         */
        val contactKind: String? = null,
        /** And how close, by name: with the kind, what Settings' defaults for the form are read by. */
        val contactCloseness: String? = null,
        /**
         * A whole form to open on: a dictated reminder that was understood but would not ring as
         * said (0.177.0), so the warning is seen where it can be fixed. The saved-form JSON the
         * editor already restores a half-written form from (`SavedEditor`). With [reminderId], put
         * on that reminder's form, which comes back dirty: Back asks before throwing it away.
         */
        val spokenForm: String? = null,
    )

    @Serializable
    data object Done

    /**
     * The routines — what counts time since the last time it was done. See `Routines.kt`.
     *
     * [focus] is the routine to bring into view: Home's overdue rows each name one, and a row
     * tapped there has to land on the routine it names rather than at the top of a list.
     */
    @Serializable
    data class Routines(val focus: String? = null, val plan: Boolean = false)

    @Serializable
    data object Settings

    /** The place watch's own account of itself, behind a button in Settings. */
    @Serializable
    data object WatchLog

    /** The encrypted backup: off by default, set up and managed behind Settings. */
    @Serializable
    data object Backup

    /** What the app knows about itself, for when something did not happen. */
    @Serializable
    data object Diagnostics

    /** How the app works, for somebody who did not write it: the gestures and what each thing is. */
    @Serializable
    data object Guide
}
