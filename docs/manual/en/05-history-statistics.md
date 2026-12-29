# 5. History & statistics

[Contents](README.md) · Previous: [Workflows](04-workflows.md) · Next: [Maintenance](06-maintenance.md)

Every use of a device is recorded automatically as a session. The **History** tab has three parts:
**Sessions**, **Statistics** and **Log**. The history card on the control page leads there too.

## Sessions

<!-- screenshot: history-sessions-list -->
![The session list grouped by Today and Yesterday](../images/en/history-sessions-list.png)

- The list is grouped by **Today**, **Yesterday**, **Earlier this week**, **Earlier this month** and
  older months. A session that is still running stands on top (**Running now**).
- Device chips filter by device. The sort chip sorts by **Date**, **Duration**, **Heating time**,
  **Temperature** or **Rating**.
- The search icon searches by workflow or note (**Search workflow or note**) and filters by stars.
- Tap a session to see its chart (**Current**, **Target**, **Pump**, **Heater**) and key figures
  such as **Duration**, **Heating** and **Highest**.

<!-- screenshot: history-session-detail -->
![A session with chart, key figures, rating and note](../images/en/history-session-detail.png)

*Rating and note:* in a session give 1 to 5 stars and tap **Add note** (**e.g. strain, effect,
taste**). The list shows both.

*Deleting:* tap **Delete** at the end of a session. For ten seconds **Undo** brings it back.

## Compare sessions

1. Tap the compare icon at the top (**Compare sessions**), or hold a session.
2. Tick the sessions, tap a group header such as **Yesterday**, or **Select all**
   (30 sessions at most).
3. The chart shows all of them on one time axis. Under **Display** choose the **Alignment**
   (**From heater on**, **From session start**, **From first workflow**), the **Curves** and the
   **Colors** (**Colorful**, **One color**, **By group**).
4. Pinch to zoom, then drag sideways to move, double tap to see everything.

<!-- screenshot: history-compare -->
![Three sessions compared on one time axis](../images/en/history-compare.png)

## Statistics

Choose **Week**, **Month**, **Year** or **All** and browse with ‹ ›. You see key figures
(**Sessions**, **Heating**, **⌀ session**, **Pumping**, **Favorite temp.**, **⌀ temperature**),
**Heating time over time**, **Favorite temperatures**, **Per device** and **Heat maps**
(**Calendar**, **Year × month**, **Day × hour**, **Weekday × hour**).

<!-- screenshot: history-statistics -->
![The statistics of a month with key figure tiles and heat map](../images/en/history-statistics.png)

## Log

The **Log** lists what happened in all sessions in plain words: targets sent and confirmed, heater,
pump, problems. Filters: device, **Errors only**, **Technical**. **Load older** loads earlier days.
The ⋮ menu copies the lines and opens the **Raw Bluetooth data** (for error reports).

<!-- screenshot: history-log -->
![The log with the entries of one day](../images/en/history-log.png)

## History settings

The ⚙ in the History tab opens **Customize history**: what the **Chart** shows, **Smoothing**, which
**Key figures** appear, the **Card on the control page** and **Storage**. The key figures of all
sessions stay for good; only older temperature curves are deleted. With the slider under
**Storage** you choose how many sessions keep their curve; the app asks before it deletes any. **Record a run log** stores with
each session what the app sent and what the device reported; it is off at first, switch it on here
if you want it.
