# 2. Connecting

[Contents](README.md) · Previous: [Getting started](01-getting-started.md) · Next: [Controlling](03-controlling.md)

## Add a device for the first time

1. Switch the Volcano or Venty on and keep it close to the phone.
2. Make sure the device is not connected to another phone, a PC or the official app.
3. In the **Device** tab tap **Add device**. The search starts by itself while no device is
   remembered yet (**Searching for devices …**).
4. Your device appears with its signal (**Signal good**, **Signal medium** or **Signal weak**). Tap it.
5. The control page opens right away and the app connects.

<!-- screenshot: device-scan-results -->
![The device search with a found Volcano and its signal](../images/en/device-scan-results.png)

> Do **not** pair the device in the phone's Bluetooth settings, especially the Venty. The app connects
> directly. See [Troubleshooting](10-troubleshooting.md).

Nothing found? Tap **Search again**, or **Stop** to end the search.

## The devices list

Every device you connected once is remembered in the **Devices** list (most recently used first).
Each row says what the device is doing, e.g. "connected · Heating to 190 °C" or "disconnected ·
Battery 64 % · last seen today 20:41".

- Tap a row, or its **Connect** button, to connect. No search is needed.
- The slider icon opens the device settings (they wait for the connection).
- A long press, or the slider icon, lets you **Edit device**: an own name (e.g. "Volcano kitchen"),
  a **Symbol** and a **Color**.
- **Forget device** removes it from the list (**Really forget?**).

<!-- screenshot: devices-list-connected -->
![The devices list with one connected and one disconnected device](../images/en/devices-list-connected.png)

## While connecting

You can use the control page before the device is connected. Controls that need the device are
disabled; a target temperature you choose now is **set when connected**.

- The connection line shows **Connecting …** or the time to the next try. Tap **Connect now** to
  try at once.
- The app keeps trying in the background until you disconnect. A device that you switch on later
  connects within about 25 seconds.
- If Bluetooth is off, the line says **Bluetooth is off · connects as soon as it is back on**.

<!-- screenshot: device-control-disconnected -->
![The control page while the device is not connected yet](../images/en/device-control-disconnected.png)

Once connected, a green dot appears in the device chip at the top of the control page.

## Switch or disconnect

Tap the device chip at the top of the control page. The **Devices** sheet opens:

- Tap another device to switch. Only one device is controlled at a time; the previous one is
  disconnected.
- **Disconnect** ends the connection and stops the background retries.
- **Add device** opens the search.

Going back from the control page keeps the device connected.
