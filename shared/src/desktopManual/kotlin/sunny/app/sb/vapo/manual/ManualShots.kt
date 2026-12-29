package sunny.app.sb.vapo.manual

import sunny.app.sb.vapo.app.AutoBackupSettings
import sunny.app.sb.vapo.app.HistorySyncSettings
import sunny.app.sb.vapo.app.SyncResult
import sunny.app.sb.vapo.storage.SyncCount
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.app.suggestedMaintenance
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.app.TutorialSettings
import sunny.app.sb.vapo.app.TutorialSection
import sunny.app.sb.vapo.app.TutorialStep
import sunny.app.sb.vapo.app.connectTutorialDevice
import sunny.app.sb.vapo.app.setTutorialActive
import sunny.app.sb.vapo.app.toggleHeater
import sunny.app.sb.vapo.settings.ControlTab
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.workflow.Workflow

/*
 * The pictures of the placeholder table in docs/manual/README.md, in the order of the table. Each
 * starts from a fresh app (ManualApp.start) and brings it to the described state with the same
 * means a user has: the demo devices, taps on the app's own texts and icons, system back.
 *
 * Not here (they need Android, see the table): widgets-home-screen, notification-control,
 * quick-settings-tile.
 */

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

/** The example workflow "Balloon stairs" (created on the first start, in the app language). */
private val ShotScope.stairs: Workflow
    get() = app.workflows.workflows.value.first { it.id == "default-volcano-stairs" }

/** Connects the demo Volcano and waits until it reports its values. */
private fun ShotScope.connectVolcano() {
    app.controller.connect(ManualApp.demoVolcano)
    settle(appMs = 2_000)
}

/** Sets the target, switches the heater on and lets [heatMs] pass (the demo heats 5 °C/s). */
private fun ShotScope.heat(target: Double, heatMs: Long) {
    app.controller.setTarget(target)
    settle(appMs = 1_000)
    app.controller.toggleHeater()
    settle(appMs = heatMs)
}

/** Stores the example sessions (today, yesterday, earlier this month). */
private fun ShotScope.addHistory() {
    val note = if (app.language == AppLanguage.German) "Zitronig, sehr mild" else "Lemony, very smooth"
    app.sessions.addDemoSessions(currentTimeMillis(), s, stairs, note)
    settle(appMs = 100)
}

/** The demo devices as remembered devices: the Volcano, and the Venty seen earlier today. */
private fun knownDemoDevices(now: Long) = listOf(
    KnownDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, DeviceModel.VolcanoHybrid, lastConnectedAt = now - 20 * MINUTE),
    KnownDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, DeviceModel.Venty, lastConnectedAt = now - 95 * MINUTE, lastBatteryPercent = 64),
)

/** Opens ⚙ settings from the control page of the connected Volcano. */
private fun ShotScope.openSettings() = tapIcon(s.appSettings)

/** All pictures that render on the desktop. */
@Suppress("LongMethod") // a plain list of pictures
internal fun manualShots(): List<Shot> = listOf(
    Shot("tutorial-step-dial") {
        app.start { it.copy(tutorial = TutorialSettings(step = TutorialStep.Dial.name, section = TutorialSection.Basics.name)) }
        app.controller.setTutorialActive(true)
        app.controller.connectTutorialDevice()
        settle(appMs = 2_000)
    },
    Shot("settings-main") {
        app.start()
        connectVolcano()
        openSettings()
    },
    Shot("device-scan-results") {
        app.start()
        // The search starts by itself without remembered devices; the demo devices answer after 0.3 s
        settle(appMs = 1_500)
    },
    Shot("devices-list-connected") {
        val now = currentTimeMillis()
        app.start { it.copy(knownDevices = knownDemoDevices(now)) }
        connectVolcano()
        heat(190.0, 10_000)
        // Back from the control page shows the devices list
        back()
    },
    Shot("device-control-disconnected") {
        app.start { it.copy(knownDevices = knownDemoDevices(currentTimeMillis()).take(1)) }
        app.unreachable = true
        app.controller.connect(ManualApp.demoVolcano)
        settle(appMs = 3_000)
    },
    Shot("device-control-heating") {
        app.start()
        connectVolcano()
        heat(190.0, 25_000)
    },
    Shot("device-control-ready") {
        app.start()
        connectVolcano()
        heat(190.0, 60_000)
    },
    Shot("balloon-measure") {
        app.start()
        connectVolcano()
        tap(s.balloonManage)
        tap(s.balloonMeasureNew)
        settle(appMs = 4_000)
    },
    Shot("control-hose-tab") {
        app.start { it.copy(controlTab = ControlTab.Hose, hose = it.hose.copy(stairs = true)) }
        connectVolcano()
        heat(185.0, 40_000)
        repeat(3) {
            app.controller.hose.startHit()
            settle(appMs = 8_000)
            app.controller.hose.stopHit()
            settle(appMs = 6_000)
        }
    },
    Shot("device-sheet-settings") {
        app.start()
        connectVolcano()
        tapIcon(s.deviceSettings)
        settle(appMs = 2_000)
    },
    Shot("settings-safety") {
        app.start {
            it.copy(
                safety = SafetySettings(
                    maxTargetOn = true,
                    maxTargetC = mapOf(DemoBlePlatform.VOLCANO_ADDRESS to 210.0),
                    heatWarnOn = true,
                    heatWarnMin = 30,
                )
            )
        }
        connectVolcano()
        openSettings()
        tap(s.pageSafety)
    },
    Shot("workflows-list-cards") {
        app.start()
        app.workflows.save(stairs.copy(favorite = true))
        connectVolcano()
        tap(s.tabWorkflows)
    },
    Shot("workflow-editor-lanes") {
        app.start()
        connectVolcano()
        tap(s.tabWorkflows)
        // A tap on an editable card opens the editor
        tap(stairs.name)
    },
    Shot("workflow-running-dial") {
        app.start()
        connectVolcano()
        app.controller.startWorkflow(stairs)
        settle(appMs = 20_000)
    },
    Shot("workflow-remote-control") {
        app.start { it.copy(remoteOnStart = true) }
        connectVolcano()
        app.controller.startWorkflow(stairs)
        // 175 °C is reached after about 31 s, then the first pump step runs 30 s
        settle(appMs = 40_000)
    },
    Shot("history-sessions-list") {
        app.start()
        addHistory()
        tap(s.history)
    },
    Shot("history-session-detail") {
        app.start()
        addHistory()
        tap(s.history)
        tap(if (app.language == AppLanguage.German) "Zitronig, sehr mild" else "Lemony, very smooth", substring = true)
    },
    Shot("history-compare") {
        app.start()
        addHistory()
        tap(s.history)
        tapIcon(s.compareSessions)
        // Yesterday's two sessions and the first of today
        tap(s.yesterday)
        tap(if (app.language == AppLanguage.German) "Zitronig, sehr mild" else "Lemony, very smooth", substring = true)
        tap(s.compareSelected(3))
    },
    Shot("history-statistics") {
        app.start()
        addHistory()
        tap(s.history)
        tap(s.statistics)
        tap(s.periodMonth)
    },
    Shot("history-log") {
        app.start()
        addHistory()
        tap(s.history)
        tap(s.sectionProtocol)
    },
    Shot("settings-reminders-maintenance") {
        val now = currentTimeMillis()
        app.start {
            it.copy(
                knownDevices = knownDemoDevices(now).take(1),
                maintenanceReminders = true,
                maintenance = mapOf(DemoBlePlatform.VOLCANO_ADDRESS to suggestedMaintenance(DeviceModel.VolcanoHybrid, s, now - 10 * DAY)),
            )
        }
        addHistory()
        connectVolcano()
        openSettings()
        tap(s.pageReminders)
    },
    Shot("maintenance-due-card") {
        val now = currentTimeMillis()
        app.start {
            it.copy(
                knownDevices = knownDemoDevices(now).take(1),
                maintenanceReminders = true,
                // Counted from two days ago: four sessions since then, the filter water (every 3) is due
                maintenance = mapOf(DemoBlePlatform.VOLCANO_ADDRESS to suggestedMaintenance(DeviceModel.VolcanoHybrid, s, now - 2 * DAY)),
            )
        }
        addHistory()
        connectVolcano()
    },
    Shot("settings-notifications-widgets") {
        app.start { it.copy(readyNotification = true, notifyWorkflowEnd = true, voiceControl = true) }
        connectVolcano()
        openSettings()
        tap(s.pageNotifications)
    },
    Shot("voice-control-message") {
        app.start { it.copy(voiceControl = true) }
        app.heardVoice = if (app.language == AppLanguage.German) "185 Grad" else "185 degrees"
        connectVolcano()
        // The message is a snackbar that hides after 4 s of frame time: capture it while it shows
        tapIcon(s.voiceButton, frameMs = 500)
        settle(appMs = 1_000, frameMs = 500)
        finalSettleMs = 500
    },
    Shot("settings-backup") {
        val now = currentTimeMillis()
        app.start {
            val sync = HistorySyncSettings(
                enabled = true, since = now - 48 * HOUR, firstDone = true, lastAt = now - HOUR, lastFileAt = now - 2 * HOUR,
                lastChangeAt = now - HOUR, lastChange = SyncResult(sessions = SyncCount(added = 2)),
            )
            it.copy(
                autoBackup = AutoBackupSettings(
                    enabled = true, folderUri = "content://manual/backups", folderName = "Backups", lastAt = now - 5 * HOUR, sync = sync,
                ),
            )
        }
        connectVolcano()
        openSettings()
        tap(s.pageBackup)
    },
)
