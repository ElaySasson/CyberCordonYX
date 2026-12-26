# CordonYX POC

An Android app for remote help. Device A shares its screen. Device B watches it and can control it.

A square in the middle of the screen is **private**. Device B sees it as black and cannot touch it. The owner of device A sees the full screen, with an orange frame around the private square.

## What you need

- A computer (Mac or Windows)
- Two Android phones or tablets (Android 8 or newer)
- A USB cable that can transfer data
- [Node.js](https://nodejs.org) and [Android Studio](https://developer.android.com/studio)
- All devices on the **same Wi-Fi network**

## Step 1: Start the server

Open a terminal in the `server` folder and run:

```
npm install
npm start
```

Write down the Wi-Fi address it prints, for example `192.168.1.35`. Keep the window open.

**Check:** open `http://YOUR_ADDRESS:8080` in the browser of each device. You should see `CordonYX signaling server is running`.

## Step 2: Prepare each device

1. Open **Settings > About phone** and tap **Build number** 7 times.
   - Samsung: it is inside **Software information**.
   - Xiaomi / POCO: tap **MIUI version** instead.
2. Open **Developer options** and turn on **USB debugging**.
3. Xiaomi / POCO: also turn on **Install via USB**.

## Step 3: Install the app

1. In Android Studio choose **File > Open** and select the `android` folder.
2. Wait until the project finishes loading.
3. Connect a device and approve the message on its screen.
4. Choose the device at the top and press the green **Run** button.
5. Do the same with the second device.

## Step 4: Share the screen

The app buttons are in Hebrew, so their position is given here.

**On device A:**

1. Type the server address in the top field (only numbers and dots).
2. Press the first button (**Start sharing**).
3. The first time, allow **display over other apps**, go back and press it again.
4. Approve the screen sharing. A **6-digit code** appears.

**On device B:**

1. Type the same address in the top field.
2. Type the 6-digit code.
3. Press the last button (**Watch**).

You should see the screen of A with a black square and a green `MASK PASS`.

## Step 5: Control the screen

**On device A, while sharing:**

1. Turn on the switch (**Allow control**).
2. The first time, the Accessibility page opens. Turn on the **CordonYX** service.
3. Go back to the app and turn on the switch again.

Now you can tap and swipe on the picture on device B. When you finish testing, turn off the CordonYX service.

## Check that it works

| Do this | This should happen |
|---|---|
| Open other apps on A | The frame and the black square stay |
| On B, tap outside the square | The tap happens on A |
| On B, tap inside the square | Nothing happens on A |
| On A, tap inside the frame | Works normally |

## How it works

- Device A paints the square black **before** the video is sent. The hidden picture never reaches device B.
- Device A checks every touch from device B and blocks touches in the square.
- Video and touches go directly between the devices and are encrypted (WebRTC). The server only connects the devices.

## Limits

- The square hides a place on the screen, not specific content. Content that scrolls out of the square can be seen and touched.
- Outside the square, the helper can do almost anything. Use it only with someone you trust.
- The connection to the server is not encrypted. This is a POC, not a finished product.

## Problems

| Problem | Solution |
|---|---|
| The server page does not open on the device | Check the address, the Wi-Fi and the firewall. If it still fails, use a phone hotspot |
| Android Studio does not show the device | Unlock it, approve USB debugging, or try another cable |
| `INSTALL_FAILED_USER_RESTRICTED` | Turn on **Install via USB** in Developer options |
| No 6-digit code | Allow "display over other apps" and press Start again |
| "Restricted setting" message | Settings > Apps > CordonYX POC > three dots > **Allow restricted settings** |