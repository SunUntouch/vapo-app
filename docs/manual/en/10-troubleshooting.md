# 10. Troubleshooting

[Contents](README.md) · Previous: [Backup](09-backup.md) · Next: [FAQ](11-faq.md)

The technical list of known device quirks is in [docs/troubleshooting.md](../../troubleshooting.md).
Here are the common problems in plain words.

## The device does not show up in the search

1. Is the device switched on and close to the phone?
2. Is it still connected to something else (a PC, the official app, a second phone)? Disconnect
   that first.
3. Is Bluetooth on? If the app says **Bluetooth is turned off.**, tap **Turn on Bluetooth**.
4. Tap **Search again**.

## The Venty shows "PAr" or pairing fails

The Venty must **not** be paired. Do not connect it in the phone's Bluetooth settings; connect it
only in the app. If you paired it already, remove it from the phone's Bluetooth settings and connect
again in the app.

## The connection does not come up or drops

- The app keeps trying by itself. Tap **Connect now** to try at once.
- Occasional failures are normal on Android; the app retries several times right away.
- After switching Bluetooth off and on, the line says **Bluetooth is off · connects as soon as it is
  back on** and connects once Bluetooth is back.

<!-- screenshot: device-control-disconnected -->
![The control page while the device is not connected yet](../images/en/device-control-disconnected.png)

## The Venty shows no current temperature

That is normal: the Venty does not report its current temperature over Bluetooth. The app shows the
target and tells you when the device is **ready**.

## The Venty switches off after about 2 minutes at temperature

That is the Venty's own automatic shutdown. In the device settings (slider icon) switch on **Keep on
while the app is connected**. While a workflow is paused or waits for "Continue", the Venty still switches off.

## Nothing happens when I touch the controls

A workflow is running, and the controls are locked while it runs (**Locked while the workflow
runs**). Tap **Unlock**, or **Pause** / **Cancel** the workflow.

## The widget shows no device

**No device remembered yet – connect it once in the app.** Connect the device once in the app, then
tap **Choose device** in the widget.

## The notification island (HyperOS) cannot be swiped away to disconnect

Swiping it away does not tell the app anything. Use the **Disconnect** button in the notification.

## The values look wrong

Compare with the device display. For an error report: **History** → **Log** → ⋮ → **Raw Bluetooth
data**, switch on **Changes only** and **Copy**. Then report the problem (see [FAQ](11-faq.md)).
