# 4. Workflows

[Contents](README.md) · Previous: [Controlling](03-controlling.md) · Next: [History & statistics](05-history-statistics.md)

A workflow is a sequence of steps the app runs for you, e.g. *heat to 175 °C → pump 30 s → heat to
185 °C → pump 30 s*. Two example workflows are there on the first start,
one for the Volcano and one for the Venty.

<!-- screenshot: workflows-list-cards -->
![The Workflows tab with workflow cards](../images/en/workflows-list-cards.png)

## Build a workflow

1. Open the **Workflows** tab and tap **New workflow** (bottom right).
2. Enter a **Name** and choose the device (**Device**).
3. Tap **Add step** and choose a step type:
   - **Temperature**: sets a target; with **Wait until reached** the next step waits for it.
   - **Pump**: pumps for a set time.
   - **Balloon**: fills a measured balloon; offered once you measured one (see [Controlling](03-controlling.md)).
   - **Wait**: waits for a set time.
   - **Heater**: **Heater on** or **Heater off**.
   - **Boost**: the Venty's heat mode.
   - **Notice**: shows a text.
   - **Wait for tap**: holds until you tap **Continue**, e.g. **Change the balloon**.
   - **Repeat**: repeats the steps before it.
4. Tap a step to change its settings. Long press it, or drag its handle, to move it.
5. **Turn the heater off at the end** (**also when cancelled**) switches the heater off when the
   workflow ends.
6. Tap **Save** in the floating toolbar. **Undo** and **Redo** are there as well.

*Temperature while pumping:* in a pump or balloon step you can change the target while the pump
still runs (**While pumping**, **After** … s, **New target**), so the device already heats up for
the next balloon.

### List or lanes

The editor has two views (**View**): **List** and **Lanes**. In the lanes view the steps are blocks
on three lanes (notices, temperature, pump). Tap a block to edit it, drag its end to change its
length, long press and drag to move it, pinch to zoom.

<!-- screenshot: workflow-editor-lanes -->
![The workflow editor in the lanes view](../images/en/workflow-editor-lanes.png)

Nothing gets lost: leaving the editor with unsaved changes asks **Discard changes?** with **Keep
editing**, **Discard** and **Save**.

## Start a workflow

- In the **Workflows** tab: **Start** on the card. The arrow next to it offers **Start · heater stays
  on**, **Start · heater off afterwards** and **Start · heater off later…**. A workflow with exactly
  one **Balloon** step also offers **Start with 2 balloons** up to **Start with 5 balloons**:
  the balloon step runs that often. After each balloon (except the last) the workflow waits with
  **Change the balloon, then tap "Continue"**, so you can put on the next one. Instead of the step
  number you see **Balloon 2 of 4**. Your saved workflow does not change.
- On the control page: the button in the gap of the ring starts the last used workflow (switch:
  ⚙ → **Workflow start in the dial**). Its arrow offers your favorites and **Record your session**.

While it runs, the ring shows the steps, and the line below shows the step, **Remote** and
**Cancel**. **Pause** stops the time and the pump; **Continue** goes on. A step **Wait for tap**
shows **Continue** in the ring.

If you switch the heater off meanwhile, in the app or on the device, the workflow ends. That way no later step
heats again by surprise.

<!-- screenshot: workflow-running-dial -->
![A running workflow in the dial with step ring and Pause button](../images/en/workflow-running-dial.png)

The controls are locked while a workflow runs (**Locked while the workflow runs**), so a stray touch
cannot change the run. **Unlock** allows changes for this run, **Lock** takes it back.

**Remote** opens a big sheet with the step, a large countdown and big buttons. To open it on every
start: ⚙ → **More** → **Workflows and recording** → **Remote control when a workflow starts**.

<!-- screenshot: workflow-remote-control -->
![The remote control sheet with countdown and big buttons](../images/en/workflow-remote-control.png)

## Record your session

Instead of building a workflow step by step, the app can learn it from you:

1. Tap **Record your session** (arrow of the start button in the ring, or **Record** in the
   Workflows tab).
2. Use the device as usual, in the app or on the device itself.
3. Tap **Done**. The app turns it into a workflow and opens the editor; save it there.

Options under ⚙ → **More** → **Workflows and recording**: **End recording when the heater goes off**
and **Long pauses as "wait for tap"**.

## Favorites, lock, sorting

- The star makes a workflow a **Favorite**: it is offered in the ring's start menu and in the
  widgets.
- The lock: **Not locked**, **Protected from deleting** or **Locked completely** (only run, copy
  and star).
- **Sort**: **Own order**, **Recent**, **Most used**, **Name**, **Device** or **Duration**. Long press
  and drag reorders the list.
- **Search** finds a workflow by name.
- Swipe a card away to delete it. For ten seconds **Undo** brings it back.
- Workflows that do not fit the connected device are folded under
  **For other devices**.

## Share and import

In the ⋮ menu of the Workflows tab: **Import from file**, **Paste from clipboard**, **Scan QR code**,
**Save all as file**, **Share all**. In the ⋮ menu of a single workflow: **Share**, **Copy as text**,
**Show QR code**, **Save as file**. Only the workflow travels; the star, lock and statistics stay on
your phone.
