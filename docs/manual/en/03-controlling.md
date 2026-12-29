# 3. Controlling

[Contents](README.md) · Previous: [Connecting](02-connecting.md) · Next: [Workflows](04-workflows.md)

## The control page

<!-- screenshot: device-control-heating -->
![The control page while the Volcano heats to 190 °C](../images/en/device-control-heating.png)

The big ring (the dial) is the centre of the page:

- *Middle:* the current temperature (large) and the target. The Venty reports no current
  temperature, so its target is shown big instead.
- *Set the target:* drag the knob along the ring or tap a place on the ring. The target
  is sent when you lift your finger. Swiping up or down away from the knob scrolls the page.
- *Heater on/off:* tap the middle of the ring (**tap to heat** / **tap to switch off**).
- *State line* inside the ring, e.g. **heating up**, **ready**, **cooling …** or **Heater off**.
  While heating it says how long it still takes as soon as the app can tell, e.g. "about 45 s to ready".
- *Colors:* orange while heating, wavy while heating up and smooth with a pulsing glow once ready;
  cyan while the pump runs.

<!-- screenshot: device-control-ready -->
![The control page when the target temperature is reached](../images/en/device-control-ready.png)

Below the ring is the target row: − and + change the target by one degree (hold to repeat). The
quick temperatures in between set a target with one tap. Change them under ⚙ → **Quick
temperatures** (**Add**, × removes one).

With a very large font the ring is replaced by a temperature bar: tap it or drag sideways to set
the target. Swiping up or down over it scrolls the page. Everything else works the same.

## Heater and pump

Left and right of the gap at the bottom of the ring are round buttons for **Heater** and **Pump**.
Off: outline with the name below. On: filled, with **on** or **on · ready** below.

If you prefer big switches below the target row, turn off ⚙ → **Switches at the dial**.

## Balloon and hose (Volcano)

The Volcano has an activity card with two parts: **Balloon** and **Hose**. Only the chosen part acts.

### Balloon

- **Pump burst** pumps for a set time (⚙ → **Pump burst length**, default 3 s).
- Choose a measured balloon in the balloon row: the pump then stops by itself when the balloon is
  full (**With a balloon chosen, the pump stops by itself when it is full.**).

To measure a balloon:

1. Tap **Balloons…** → **+ Measure a new balloon**.
2. Put an empty balloon on and start the measurement (**Measuring – the pump is running**).
3. Tap **Full** as soon as the balloon is full. If you switch the pump off elsewhere (notification, device), the
   time stands still; **Full** keeps it.
4. Give it a name (**Name of the balloon**). Add more measurements with **+ Measurement**; the app
   averages them.
5. **Stop point (safety margin)** sets how full it gets (default 95 %).

<!-- screenshot: balloon-measure -->
![Measuring a balloon with the Full button](../images/en/balloon-measure.png)

### Hose

- **Draw** starts a countdown for one draw (**Length of a draw**, default 8 s) and counts the draws.
- **Temperature stairs** raises the target after every few draws, up to a limit.
- **Heater off when idle** switches the heater off after a while without a draw, but not while a workflow is running.
  While the workflow is paused or waits for **Continue** the time counts; after it the workflow ends as well.

<!-- screenshot: control-hose-tab -->
![The hose part with draw button, counter and temperature stairs](../images/en/control-hose-tab.png)

## Venty: heat mode

On the Venty choose the **Heat mode**: **Normal**, **Boost** or **Superboost**. The boost offsets
themselves are set in the device settings (**Boost offsets**). The control page also shows the
battery.

## Keep the screen on

The sun icon at the top switches between three modes; the same choice is under ⚙ → **Keep screen
on**: **Off**, **While connected** or **While active** (**While active: while heating, pumping or
running a workflow.**).

## Device settings

Tap the slider icon on the control page (**Device settings**). **These settings are stored in the
device.**

- Volcano: **Auto-off after**, **Display brightness**, **Vibration**, **Display on the device**
  (°C/°F), **Display on while cooling**.
- Venty: **Display brightness**, **Vibration**, **Display on the device**, **Boost offsets**.
- **Keep on while the app is connected** (stored in the app): pushes the automatic shutdown back
  while heating. While a workflow is paused or waits for "Continue" it does not: the device then
  switches off after its own time.
- Device info: **Serial number**, **Firmware**, operating times.

<!-- screenshot: device-sheet-settings -->
![The device settings sheet of the Volcano](../images/en/device-sheet-settings.png)

## Safety limits

Optional limits, e.g. when friends use the app without an introduction. All are off until you switch
them on: ⚙ → **More** → **Safety**.

- **Limit the target temperature**: no target above the chosen value, also for workflows, the hose
  mode and targets set on the device itself. On the Venty the boost offsets count too: a boost mode that would
  pass the limit even with the lowest target is refused, and one chosen on the device goes back to normal.
- **Warn after long heating without operation**: a notification with **Heater off** and **Keep
  heating** when nobody changed anything for the set time.
- **Then switch the heater off**: when nobody reacts to the warning. A running workflow ends then. **Try it** shows the warning
  once.

<!-- screenshot: settings-safety -->
![The Safety page with the target limit switched on](../images/en/settings-safety.png)
