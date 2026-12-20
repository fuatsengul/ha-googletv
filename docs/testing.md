# Testing without a real home

**Explore demo** provides sample content without any connection. To exercise the network, player and reconnect code, a developer can instead run the small Python simulator on a trusted computer. It binds to loopback, imitates a subset of the Home Assistant API and generates a moving colour field. It accepts dummy credentials and has no authentication. Never use real credentials with it.

Use a fresh emulator or a separate debug build for this test. Pick the intended device with `adb -s SERIAL` when more than one device is connected.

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

- Enable the shortcut and open the panel. With no pins, confirm the simulator receives no camera offers. Select **Edit pins** and pin Garden, Porch and Pendant. Move Pendant earlier with Left and press Back. Check the same order in Overview after restarting the app.
- Adjust Pendant with Left and Right. Check the percentage and fill against the simulator log. Hold a direction and check the final value on release. OK should send one power command. Both cameras should continue playing during light updates.
- Select a camera. Reopen the panel while it floats. Check that the other visible camera starts without moving focus. Try changing corners and closing the floating camera.
- Pin Studio too. Scroll and focus the third camera, checking that at most two feeds stay connected. Dismiss the panel with no floating monitor and check that all connections close. Turn off **Live camera cards** and check that previews stay closed while manual floating still works.

### Delayed responses

Run the simulator with `SAMPLE_LIGHT_DELAY=0.45 SAMPLE_STREAM_DELAY=5 .venv/bin/python tools/sample_home.py`. With a stream delay set, the simulator serves a test snapshot too. Check that the panel shows **Snapshot** then **LIVE**. With the pendant on, press OK and immediately press Right three times. Check that it ends at 15%. Rapidly press OK twice and verify it returns to the previous power state. Close the panel immediately after dimming and verify the last level is sent.

## Remote troubleshooting

Start with **Settings → Open panel** to test overlay permission separately from input. An ordinary ADB key command may skip Android's accessibility filter even when a hardware remote works. Use a physical remote or a virtual hardware remote on a test emulator. In **Learn button**, press the intended button once. If the TV handles it before Android can deliver it, choose a supported alternative.

On TCL firmware that reports key code 4001 for the physical TV key, both **Learn button** and the default **TV** binding should resolve to Android's TV key (170). Test a single press, a hold and release, and another press. The panel should open once and then close. Selecting a different shortcut should allow the TV key to pass through. Never map scan code 240 on its own because it can represent unrelated buttons.

Some TCL firmware blocks background binding after reboot or a package update. Check that the shortcut is enabled in Accessibility. If it only works after starting the dashboard, look for the per-app startup permission in the TV's settings. On affected TCL firmware, an authorised developer can check the app-specific operation with:

```sh
adb shell cmd appops get org.hagoogletv AUTO_START
```

If TCL reports a rejection for this package, and you want the shortcut service available after reboot, allow startup for this app alone with `adb shell cmd appops set org.hagoogletv AUTO_START allow`. Toggle the shortcut service off and on in Accessibility. Restore the original mode when disabling the shortcut. Other manufacturers may not implement this operation. See the [TCL startup investigation](https://www.dealmobile.co.uk/writing/decluttering-a-tcl-google-tv).
