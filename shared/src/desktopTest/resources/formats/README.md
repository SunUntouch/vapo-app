# Files of released versions

Each folder holds files as that version of the app wrote them, with invented data. `FrozenFormatTest` reads them with the
current code and compares every value, so an update never loses what a user has stored.

- The files are never changed, not even their line endings (`.gitattributes`); the test knows their checksums.
- A version that stores something new or in another way gets a folder of its own. The older folders stay.
- A field the files do not have yet is fine, it takes its default. A field or name they do have must be read for ever, or be
  migrated on purpose; then the migrated value is what the test expects.

| File | What it is |
|---|---|
| `data/` | the data folder of the app: settings, workflows, usage, the list of the sessions, one file per curve, and the notes about damaged files |
| `vapo-backup-*.json` | the backup of this phone |
| `vapo-desktop-backup-*.json` | a backup of a PC |
| `shared.vapo.json` | shared workflows as a file |
| `shared-qr-code.txt` | a workflow as in the QR code and the clipboard |
| `restore/` | the data folder while a backup is being restored, cut off after settings, workflows and usage |
| `restore-given-up/` | the two notes about a restore that failed at three starts, and after it was given up |

`window.json` of the PC app is in the same folder of `desktopApp/src/jvmTest/resources`. Not here, because no later version
reads them: the lock file of the PC app (a process number), the copies `*.damaged` and the Bluetooth log for copying.

## How a folder is made

The files come out of the storage code of the release itself, never out of a later version:

1. `git worktree add --detach ../vapo-release v<version>`, and `local.properties` copied into it.
2. Write down the data in `Release<version>.kt` (beside `Release100.kt`): no field with its default, every kind of step, event
   and failure once, nothing real.
3. Copy it into `shared/src/desktopTest/kotlin/sunny/app/sb/vapo/app` of that worktree, and `Generator.kt.txt` as `Generator.kt`
   beside it (extended by what is new). It saves the data through the repositories and the export of the app.
4. `./gradlew :shared:desktopTest --tests "*app.Generator"` there writes `shared/build/formats`; copy it into the new folder.
   The same for `desktopApp`: its `Generator.kt.txt` goes to `desktopApp/src/jvmTest/kotlin/sunny/app/sb/vapo/desktop/Generator.kt`
   (`:desktopApp:jvmTest --tests "*desktop.Generator"`).
5. Look through the files, add them with their checksums to `FrozenFormatTest`, and remove the worktree.

The generator of `shared` sets the time zone UTC, because the statistics and the usage count by local days.
