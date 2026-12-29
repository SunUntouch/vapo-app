# 9. Backup

[Contents](README.md) · Previous: [Voice control](08-voice-control.md) · Next: [Troubleshooting](10-troubleshooting.md)

A backup keeps your workflows, balloons, settings, remembered devices, maintenance tasks, the history and
the usage statistics in one file, e.g. before you change phones. Open ⚙ → **More** → **Back up and restore**.

**Never taken from a backup** are the safety limits, the automatic backup with its folder, the sync, and widgets. They
belong to the device, and a foreign or old backup must never switch your protection off.

<!-- screenshot: settings-backup -->
![The page Back up and restore with automatic backup switched on](../images/en/settings-backup.png)

## Create a backup

1. Tap **Create backup**.
2. Choose where to save the file (e.g. Downloads or a cloud folder).
3. Wait for the message **Backup saved**. It says how many sessions, workflows and balloons the file holds.

## Restore

1. Tap **Restore** and choose the backup file. You can also share a backup file to the app or open it
   with the app.
2. The app shows the date and contents and asks **Open the backup?**.
3. Choose:
   - **Merge**: sessions, workflows and balloons missing here are added. Nothing is deleted. Settings,
     remembered devices, maintenance tasks and usage statistics do not come along. This brings the histories of
     phone and PC together without losing a session.
   - **Replace**: the backup **replaces** everything in the app. What is only here is deleted. Safety
     limits, automatic backup, sync and widgets stay as they are on this device.

The app suggests the button that fits: **Replace** while there is nothing of yours on the device, otherwise
**Merge**.

You may turn the phone, switch Bluetooth off or leave the app while it restores. If the app is
ended in between, it finishes the restore at the next start. What you record until then stays.

**"History rebuilt"**: when the list of your sessions is missing or damaged, for example after a power failure, the app
builds it again from the stored curves. Notes, stars and older sessions without a curve are missing then. To get them
back, open a backup from before that, if you have one, and choose **Merge**. With automatic backup there is no hurry: if the last
one still holds them, the app keeps it in the backup folder as `vapo-kept-backup-<date>.json` (on the PC
`vapo-desktop-kept-backup-<date>.json`). Take that file then.

A backup from a newer app version is refused, or the app tells you that it leaves out what it does not know.
It is best to update the app first.

## Moving to a new installation

This is how all your data comes along, to a new phone or to an app that you install anew:

1. In the old app tap **Create backup** and wait for **Backup saved**. Keep the file outside the app, e.g. in
   Downloads or in a cloud folder.
2. Install the new app and open it. On the same phone you may have to uninstall the old app first; that deletes
   its data, so check first that the file from step 1 is there.
3. In the new app open **Back up and restore**, tap **Restore**, choose the file and then **Replace**.
4. Set up again what is never taken from a backup; the app lists it after restoring:
   - the **safety limits** (⚙ → **More** → **Safety**),
   - the **automatic backup** with its folder,
   - the **sync** with the other device.
5. Place widgets and the quick settings tile again.

**Choosing the old backup folder too early does no harm:** while the new app is still empty, it does not
overwrite a backup with your data. It tells you so.

## Automatic backup

The app can back up by itself once a day into a folder you choose.

1. Under **Automatic backup** switch on **Back up daily into a folder**.
2. Tap **Choose folder** and pick a folder in the system dialog. Tip: a folder that the Nextcloud app
   uploads, or the Nextcloud storage itself.
3. Choose how many daily files to keep (default 7). Older backup files are deleted; other files in
   the folder are never touched.

The backup runs when the app starts, when it goes to the background and after a session; it writes
only when something changed. A session has ended when you disconnect the device or it
has been out of reach for two minutes. If the app is
ended in the middle of a session, the session gets into the backup at the next start. **Back up now** writes right away. If it fails (folder gone, access
revoked), the page shows it.

**One phone and one PC per folder:** two phones (or the old and the new app on one phone) would overwrite each
other's daily file. Choose a folder of its own for each.

If the newest backup in the folder holds sessions, notes, workflows, balloons, devices or maintenance tasks that are missing on
this device and that you did not delete here (e.g. after a damaged history), the app first keeps it as
`vapo-kept-backup-<date>.json`, at most once a day. These files are never deleted by the app; when you no longer need one,
delete it yourself. When there are 10 of them, or the copy of the day holds something else, the app writes nothing and
tells you.

## Sync phone and PC

If you use the app on your phone and on your PC, both can sync their history and workflows. They need
a shared folder for this, for example through Nextcloud.

1. On **both** devices switch on the automatic backup and choose the **same** folder.
2. On both devices switch on **Sync history and workflows**.

The sync runs when the app starts, when you come back to it and with **Sync now**. When something
changed, a short message tells you.

- **Sessions, notes, stars and workflows**: the newer change counts.
- **Changed on both devices** before they synced? Nothing is lost: of a workflow the other version stays
  as a copy "… (phone)" or "… (PC)", and a note gets the text of both. The same goes for a workflow you have
  open in the editor while a new version arrives: yours is saved as a copy.
- **Update the app on phone and PC together**, and sync once on both before you do. While one of them still runs an older version, superfluous copies of
  workflows can appear and deleted note lines can come back.
- **"A backup is dated in the future"**: the clock of one device is or was wrong, and then the app cannot tell for sure
  which backup is the newest. Check date and time on both devices. If they are right, delete the file named there
  in the backup folder.
- **Deleting** works on both devices, but only from switching on. What you deleted on one device
  before stays on the other. If you changed something on one device while you deleted it on the other, it stays.
- **The first sync** loses no workflow: when the same workflow differs on the two devices, the version
  that is replaced stays as a copy "… (phone)" or "… (PC)".
- **Settings and safety limits** stay separate on each device. A **balloon** that is missing here is added; its
  fill time and deleting it stay a matter of each device. Balloon steps use the fill time of this device; for an added balloon that is the other device's time until you measure it here.
- **Sessions with demo devices** stay on the device you recorded them on.
- If you restore an old backup with **Replace**, the next sync brings newer versions back from the
  other device. Switch the sync off first if you do not want that.
