package sunny.app.sb.vapo.app

import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.LimitRefusal
import sunny.app.sb.vapo.device.SwitchPart

/**
 * Messages from [VapoController] to the UI (shown as a snackbar). Typed instead of finished text,
 * so the UI can show them in the active language (see sunny.app.sb.vapo.i18n.Strings.message).
 * [ScanFailed] & co. carry the technical exception text as detail.
 */
sealed interface AppMessage {
    data class ScanFailed(val detail: String) : AppMessage
    data class ConnectFailed(val detail: String) : AppMessage
    data class CommandFailed(val detail: String) : AppMessage
    data object NoDevice : AppMessage
    /** The pump was asked for by voice, but the connected device ([model]) has none. */
    data class NoPump(val model: DeviceModel) : AppMessage
    /** The remembered device [name] is of a model this version does not know, so it cannot connect it (inbox/vapo-app#145). */
    data class UnknownModel(val name: String) : AppMessage
    /** A workflow was started while the recording mode is active. */
    data object BusyRecording : AppMessage
    /** Recording was started while a workflow is running. */
    data object BusyWorkflow : AppMessage

    /** The guided tour cannot start while a workflow runs or a recording is on (#18). */
    data object TutorialBusy : AppMessage

    /** The guided tour ended by itself: [device], a real one connected meanwhile, would stay on without it (inbox/vapo-app#149). */
    data class TutorialEndedFor(val device: String) : AppMessage
    data object NothingRecorded : AppMessage
    /** What the speech recognition heard; [understood] = it was executed as a command. */
    data class VoiceHeard(val heard: String, val understood: Boolean) : AppMessage
    /** No speech recognition available on this device. */
    data object VoiceUnavailable : AppMessage
    /** The quick settings tile is already in the quick settings. */
    data object TileAlreadyAdded : AppMessage
    /** Nothing importable in a shared text/file/QR code. */
    data object ImportNothing : AppMessage
    data class Imported(val count: Int) : AppMessage
    /** Workflow text copied to the clipboard. */
    data object CopiedToClipboard : AppMessage

    /** A full backup was written to the chosen file, with this many sessions, workflows and balloons. */
    data class BackupSaved(val sessions: Int, val workflows: Int, val balloons: Int) : AppMessage
    /** A full backup was restored. */
    data object BackupRestored : AppMessage
    /** A full backup was merged in: how many sessions, workflows and balloons were new (inbox/vapo-app#122). */
    data class BackupMerged(val sessions: Int, val workflows: Int, val balloons: Int) : AppMessage
    /** The opened backup comes from a newer app version. */
    data object BackupTooNew : AppMessage
    /**
     * The workflow in the editor was replaced meanwhile (sync, restored backup) or locked, so the edits were saved as a workflow
     * of their own, [name] (inbox/vapo-app#141).
     */
    data class EditsSavedAsCopy(val name: String) : AppMessage
    /** The opened file or scanned code with workflows comes from a newer app version. */
    data object WorkflowsTooNew : AppMessage
    /** The workflow [name] was not started: it has a step this version does not know. */
    data class WorkflowNotUnderstood(val name: String) : AppMessage
    /** The workflow [name] was not started: its repeats make too many steps of it (inbox/vapo-app#136). */
    data class WorkflowTooLong(val name: String) : AppMessage
    /** The workflows [names] of an opened file or scanned code are not offered, for the same reason. */
    data class ImportTooLong(val names: List<String>) : AppMessage
    /** The workflow [name] was not started: it is made for [needed], another device is active (inbox/vapo-app#148). */
    data class WorkflowOtherDevice(val name: String, val needed: DeviceModel) : AppMessage
    /** A widget or shortcut could not start the workflow [name]: it fits none of the known devices (inbox/vapo-app#148). */
    data class NoFittingDevice(val name: String) : AppMessage
    /** The opened file or scanned code is one of ours, but cannot be read: from a newer app version, or damaged. */
    data object FileNewerOrDamaged : AppMessage
    /** The opened file does not fit into the memory of this device. */
    data object FileTooLarge : AppMessage
    /** The automatic backup wrote [fileName] ("back up now"). */
    data class AutoBackupWritten(val fileName: String) : AppMessage
    /** The automatic backup failed (shown once, until it works again). */
    data class AutoBackupFailed(val detail: String) : AppMessage
    /** The backup folder held data that is not on this device; that file was kept as [fileName] (inbox/vapo-app#139). */
    data class AutoBackupKept(val fileName: String) : AppMessage
    /** No automatic backup: this device has nothing yet, but [fileName] in the folder does (inbox/vapo-app#139). */
    data class AutoBackupLeftAlone(val fileName: String) : AppMessage
    /** The history sync with the device [other] did [result] (nothing: only told after "sync now"). */
    data class Synced(val other: BackupSource, val result: SyncResult) : AppMessage
    /** "Sync now" found no backup of the device [other] in the folder. */
    data class SyncNoFile(val other: BackupSource) : AppMessage
    /** "Sync now" could not read the newest backup of the device [other]. */
    data class SyncSkipped(val other: BackupSource, val reason: SkipReason) : AppMessage
    /** "Sync now" failed. */
    data class SyncFailed(val detail: String) : AppMessage
    /** Writing an exported file failed. */
    data object SaveFailed : AppMessage
    /** An opened file could not be read (no read permission, I/O error; inbox/vapo-app#125). */
    data object ReadFailed : AppMessage
    /** The manual pump stopped by itself at the balloon limit. */
    data object PumpAutoStopped : AppMessage
    /** Hose mode: the heater was switched off after the idle time without a hit. */
    data object HoseIdleOff : AppMessage
    /** A balloon measurement ran too long without "full" and was stopped. */
    data object BalloonMeasureTooLong : AppMessage
    /** Safety limit (#11): a target above [limitC] was set back to the limit. */
    data class TargetLimited(val limitC: Double) : AppMessage
    /**
     * A boost mode or offset was refused, because it cannot stay below the safety limit (inbox/vapo-app#135).
     * [workflow] = name of the workflow that was not started for that reason, null = a command by hand.
     */
    data class LimitRefused(val refusal: LimitRefusal, val workflow: String? = null) : AppMessage
    /** The same for a boost mode chosen on the device: the app switches back to normal. */
    data class BoostEnded(val refusal: LimitRefusal) : AppMessage
    /**
     * Safety limit (#11): the heater was switched off after long heating without operation. [workflow] = name of the
     * workflow that was ended for it (inbox/vapo-app#136), null = none was running.
     */
    data class SafetyHeaterOff(val workflow: String? = null) : AppMessage
    /** The device does not confirm that [part] is off; it may still be running (inbox/vapo-app#134). */
    data class SwitchOffOpen(val part: SwitchPart) : AppMessage
    /** [part] is off after all: after [SwitchOffOpen], or caught up with after a reconnect. */
    data class SwitchedOffLate(val part: SwitchPart) : AppMessage
    /** Desktop: a real device was chosen, but the Bluetooth helper is missing or gave up (inbox/vapo-app#137). */
    data object BluetoothUnavailable : AppMessage
}

/** The text of an error for a message or the log; its type if it has none. */
internal fun Exception.detail(): String = message ?: this::class.simpleName ?: "?"
