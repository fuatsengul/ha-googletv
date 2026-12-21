# Testing without a real home

**Explore demo** provides sample content without any connection. To exercise the network, player and reconnect code, a developer can instead run the small Python simulator on a trusted computer. It binds to loopback, imitates a subset of the Home Assistant API and generates a moving colour field. It accepts dummy credentials and has no authentication. Never use real credentials with it.

Use a fresh emulator or a separate debug build for this test. The APK has no x86 code, so the emulator needs an ARM system image. Pick the intended device with `adb -s SERIAL` when more than one device is connected.

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r tools/requirements-test.txt
adb reverse tcp:39152 tcp:39152
.venv/bin/python tools/sample_home.py
```

1. Connect the app to `http://127.0.0.1:39152` with dummy values in both sign-in fields. The reverse mapping carries signalling. The WebRTC peer also needs a direct network route between the emulator or TV and the computer for media.
2. Select the pendant and change its brightness. Check that the dashboard updates. In Sensors, open Temperature and scroll down, then Back out of the group.
3. Open Cameras and focus Studio. With live cards enabled, video should start after a short pause. Select the card to open the larger player. Try full screen and Back.
4. Choose Float and allow the overlay in Android settings. Choose Float again and press Home. Check that video is still changing over the launcher. Some devices hide overlay windows when taking screenshots.
5. Interrupt the simulator. The app should show connection loss instead of a stale image. Restart the simulator and watch for automatic recovery.
6. Reopen the app, stop the monitor, and sign out of the test home. Stop the simulator and remove the test mapping with `adb reverse --remove tcp:39152`.

Always test a signed, optimised release too. The native WebRTC library discovers JNI classes at runtime, which a debug-only test cannot validate after shrinking.

## Quick controls with the simulator

- Enable the shortcut and open the panel. With no pins, confirm the simulator receives no camera offers. Select **Edit pins** and pin Garden, Porch and Pendant. Move Pendant earlier with Left and press Back. Check the same order in Home after restarting the app.
- Adjust Pendant with Left and Right. Check the percentage and fill against the simulator log. Hold a direction and check the final value on release. OK should send one power command. Both cameras should continue playing during light updates.
- Select a camera. Reopen the panel while it floats. Check that the other visible camera starts without moving focus. Try changing corners and closing the floating camera.
- Pin Studio too. Scroll and focus the third camera, checking that at most two feeds stay connected. Dismiss the panel with no floating monitor and check that all connections close. Turn off **Live camera cards** and check that previews stay closed while manual floating still works.

### Two floating cameras

1. Pin Garden and Porch in the simulator. Float Garden, reopen the TV panel, then select Porch. With fresh settings, verify both moving feeds are side by side at the top right with a small gap. At 1080p the gap should be 12 pixels.
2. Open the panel. On the first camera’s size row press Right four times, then press Down and Left three times. Starting from 28%, the saved widths should be 36% and 22%. On Porch, press OK to visit bottom right, bottom left and top left. Verify no reconnects in the simulator log. The hint should now show **OK → Off**. Press OK to stop Porch. Check the row stays focused and reads **Off** without reopening a preview. Garden should keep playing. Press OK to restart Porch at top right with its saved width.
3. Enlarge both to 46%. Move them to the same corner and check that they fit side by side beside the open panel, aligned at the top or bottom. Dismiss the panel and verify both return to 46% with the gap intact. Repeat for all four corners. Try Studio with two windows already open and confirm neither is replaced.
4. In the dashboard open **Floating**. Resize one window and close the other. The remaining stream should keep playing. Verify **Close both** with two feeds. Relaunch the app and check that streams do not start as floating windows by themselves. Float the same cameras in reverse order to check their saved sizes.
5. Interrupt the simulator. Check that both windows indicate the outage and reconnect after restart. Close one while offline and verify that only the remaining camera reconnects.

### Delayed responses

Run the simulator with `SAMPLE_LIGHT_DELAY=0.45 SAMPLE_STREAM_DELAY=5 .venv/bin/python tools/sample_home.py`. With a stream delay set, the simulator serves a test snapshot too. Check that the panel shows **Snapshot** then **LIVE**. With the pendant on, press OK and immediately press Right three times. Check that it ends at 15%. Rapidly press OK twice and verify it returns to the previous power state. Close the panel immediately after dimming and verify the last level is sent.

## Home and the light controller

1. Pin two sample cameras and a light. Cold-start the app. Check that the navigation rail is collapsed and both camera labels change to **LIVE**.
2. Select the light with OK. Press Down twice, then Right three times. Verify one off command and a final 15% brightness. Press OK to return to the same tile. Check that both feeds stayed connected.
3. Select Garden and choose **Hide**. Restart the app, check that Garden is absent from both Home and the panel, then restore it from Settings. Check that its original position returns.
4. Turn off live cards. Confirm that Home starts no camera streams and manual viewing still works.

## Shortcut after an update

Use the simulator on a dedicated emulator. Its log shows `socket opened` and `socket closed` separately from WebRTC events.

1. Sign in, pin a camera and a light, enable the shortcut and return to the launcher. Install a same-signature update in place. If needed, re-enable the service in Android Accessibility. Do **not** launch the dashboard yet.
2. Open the shortcut. Wait for live readings and dim a light. Open **Edit pins** and unpin a row. Its checkmark and number should disappear immediately, with focus still on that device. Pin it again, move it and verify the updated numbers before leaving the editor. Back and Done both finish editing.
3. Clear the last pin, close the panel and reopen it. The panel should stay empty until you choose new pins. Confirm that a restart preserves the change. Pin a camera again.
4. Close and reopen the panel several times within 90 seconds. With no monitor or dashboard, the stream should close immediately on dismissal and the control socket should stay open. After the last dismissal, wait 90 seconds and check that the socket closes too.
5. Interrupt the simulator with the panel open. Verify stale lights cannot send commands. Restart the simulator and confirm the same panel recovers without reopening it. Float a feed, reopen the panel and move the camera. The monitor should keep playing when the panel closes.

## Remote troubleshooting

Start with **Settings → Open panel** to test overlay permission separately from input. An ordinary ADB key command may skip Android's accessibility filter even when a hardware remote works. Use a physical remote or a virtual hardware remote on a test emulator. In **Learn button**, press the intended button once. If the TV handles it before Android can deliver it, choose a supported alternative.

On TCL firmware that reports key code 4001 for the physical TV key, both **Learn button** and the default **TV** binding should resolve to Android's TV key (170). Test a single press, a hold and release, and another press. The panel should open once and then close. Selecting a different shortcut should allow the TV key to pass through. Never map scan code 240 on its own because it can represent unrelated buttons.

Some TCL firmware blocks background binding after reboot or a package update. Check that the shortcut is enabled in Accessibility. If it only works after starting the dashboard, look for the per-app startup permission in the TV's settings. On affected TCL firmware, an authorised developer can check the app-specific operation with:

```sh
adb shell cmd appops get org.hagoogletv AUTO_START
```

If TCL reports a rejection for this package, and you want the shortcut service available after reboot, allow startup for this app alone with `adb shell cmd appops set org.hagoogletv AUTO_START allow`. Toggle the shortcut service off and on in Accessibility. Restore the original mode when disabling the shortcut. Other manufacturers may not implement this operation. See the [TCL startup investigation](https://www.dealmobile.co.uk/writing/decluttering-a-tcl-google-tv).
