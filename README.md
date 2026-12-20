# ha-googletv

A community-built Home Assistant dashboard for Android TV and Google TV. Designed for a D-pad, with one account per TV. No additional Home Assistant component or hosted service is required. Developed by OpenAI Astra. 

![Dashboard with sample lights, sensors and camera](docs/demo.png)

## Try it

Run **Explore demo** to browse a sample home and change simulated lights. Demo mode works offline and contains no camera recordings. Open **Settings → Exit demo** to return to setup.

### Connect a home

Use a dedicated non-administrator account. Everyone who can use the remote can operate the devices exposed by this app. Use HTTPS with a trusted certificate. Plain HTTP is supported for private networks and sends credentials and data without transport encryption.

1. Choose **Sign in on TV** and enter the server origin, for example `https://home.example.org`. Use a root URL without a dashboard path. For a local server you can include a port.
2. Enter a local Home Assistant username and password. The built-in provider flow may change between Home Assistant versions. For MFA, SSO or a custom provider, choose **Use token** and supply a [long-lived access token](https://www.home-assistant.io/docs/authentication/) from the account's security settings.
3. Alternatively, with Python 3 and an authorised Android Debug Bridge connection, select **Connect from computer**. Run `python3 tools/pair.py` or `python3 tools/pair.py -s SERIAL` on your computer. Enter the eight digits shown on the TV within two minutes. The helper uses a temporary ADB forward. Enter credentials only at the prompts. Use a trusted computer and debugging connection and disconnect ADB after setup.

The TV stores a refresh token or supplied long-lived token, favourites and optional RTSP addresses encrypted using Android Keystore. It does not save the sign-in password. **Settings → Sign out** clears the local session and attempts to revoke the app's refresh token. Revoke personal tokens yourself in Home Assistant. For a lost TV, revoke its access from Home Assistant.

## Remote controls

- Move Up and Down on the sidebar, then press Right or OK to open a page. Back returns to the sidebar. Back from a room or sensor group first returns to the group list.
- **Home** shows up to two pinned cameras at the top, then compact controls in pin order. Hold OK on a device to pin or unpin it. Press Left from the first column or Back to expand navigation. Use Right or OK to enter a section.
- **Rooms** groups entities by Home Assistant area. An entity's area takes precedence over its device's area. Without registry access, entities remain available under Unassigned.
- **Lights** and the other dashboard grids open a small controller when you press OK on a light. Up turns it on, Down turns it off and Left/Right adjust brightness in five-point steps on dimmers. OK or Back closes the controller. **Switches** includes input booleans. **Scenes** includes scripts. Those actions can affect other devices. Confirm their effects in Home Assistant before using them on a shared TV.
- **Sensors** groups readings and binary sensors by device class. Climate, lock, cover, humidifier and water heater states are read-only under Rooms.
- **Settings** controls reconnection, sign-out, the floating monitor's corner and overlay permission.

![Light controller in the sample home](docs/light-control.png)

## Quick controls over other apps

1. Open Settings in the app. Allow **Display over other apps**.
2. Select **Enable shortcut**, then turn on **HA Google TV shortcut** under Android Accessibility. Both permissions are optional. The dashboard works without them.
3. Press **TV** during playback to open the side panel. Use **Up/Down** to move between controls. Back or TV dismisses the panel. It also closes after a minute of inactivity.
4. In Settings, **Open panel** checks the overlay independently. **Test monitor** shows a synthetic clock for up to 90 seconds without contacting a camera. **Learn button** listens for a supported TV key for 45 seconds. Press a TV-specific key to set it as your shortcut, or Back to cancel. Regular navigation, keyboard, PIN and power buttons cannot be assigned.
5. If your firmware reserves TV, cycle **Key** in Settings to use a colour button, Guide or Input instead. Disable the accessibility service to return the selected key to Android.

| In the panel | Remote control |
| --- | --- |
| Edit pins | **OK** pins or unpins a device. On a numbered pin, **Left/Right** moves it earlier or later. **Done** or **Back** returns to the controls. The order also applies to Home on this TV. |
| Light | **OK** toggles power. On dimmable lights, tap **Left/Right** for 5 percentage points or hold to adjust continuously. The fill shows the requested brightness while Home Assistant catches up. Repeated presses are combined so that each light receives one command at a time. Left stops at 1% and Right from off starts at 5%. |
| Camera | **OK** floats the camera over playback. Press **TV** again for **Change corner** or **Close camera**, or pick a different camera. |
| Sensor | Hold **OK** on a sensor in the dashboard to pin its reading to the panel. |

Pinned cameras automatically show silent video while their cards are visible. The panel reserves up to two streams, including any floating camera. Focus another card to prioritise it. If video takes time to start, the card tries the Home Assistant still image every four seconds. Only video with incoming frames is labelled **LIVE**. Suggestions and the pin editor never start previews. Turn off **Settings → Live camera cards** if you prefer to open cameras manually.

On TCL TVs, **TV** also recognises the vendor-specific button used by the RC902N_M3 remote. If **Key · TV** is already selected, there is no need to learn it again. **Input** remains a separate choice.

Android sends key events to the opt-in accessibility service before app delivery. The service filters only the selected shortcut and does not record keys or retrieve window content. The panel is an Android overlay and takes D-pad focus while open. Protected apps may hide it. When the panel is open a floating camera shifts left if necessary to leave the controls visible.

## Cameras

In **Cameras**, hold OK to pin a feed. When live cards are enabled, the first two pinned cameras start silently on Home. A floating camera uses one of those two streams. In the Cameras grid, resting focus on a feed starts live video. Other tiles use snapshots refreshed about every ten seconds.

To remove a duplicate, select its feed and choose **Hide**. If it is floating, close the monitor first. This hides only that entity on this TV and keeps its pin order and source address. Use **Settings → Hidden cameras → Restore** to bring it back. The Home Assistant entity and other TVs are unaffected.

Select a camera for the larger player. Audio starts muted. Use **Full screen**, then OK or Back to return. The app does not record video. Loss of frames triggers a reconnect attempt. Repeated failures back off to at most one attempt every 30 seconds. This viewer cannot guarantee continuous monitoring or alerts.

The default route uses Home Assistant's camera capabilities and WebRTC signalling. The receiver uses local ICE candidates without external STUN or TURN servers. The TV needs a reachable network path to the stream provider, such as go2rtc. HTTPS access to Home Assistant alone does not ensure that the media path works. HLS is a fallback when advertised by the server.

For a camera with a direct route, **Source** accepts an optional RTSP address. The player uses RTSP over TCP. Prefer a low-resolution substream for a busy TV. Clear the override to restore Home Assistant negotiation. Use a trusted LAN and a camera account with minimal privileges.

**Float** starts a silent, non-interactive video window above other apps after you allow Display over other apps. Return to HA Google TV and choose **Stop monitor** to close it. While using the dashboard the overlay moves to the lower right to keep the stop control accessible. Some apps, inputs and TV firmware suppress overlays. Automated pop-ups, two-way audio and pan/tilt controls are not implemented.

## Build and test

Use JDK 21, the Android SDK with platform 37.2, and the Gradle wrapper. Set `ANDROID_HOME` or create an ignored `local.properties` with `sdk.dir`. The app targets Android TV 10 or later. APKs contain ARM code only (`arm64-v8a`, `armeabi-v7a`), so use an ARM emulator image.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Debug builds have a separate application ID. Use `./gradlew :app:assembleRelease` to build an optimised unsigned APK. Sign with your own Android key and keep it outside the repository. Keep the same signing key for future updates.

See [Testing without a real home](docs/testing.md) for a local WebSocket and WebRTC simulator.

### Project map

| File | Responsibility |
| --- | --- |
| Account.kt | Sign-in, refresh and encrypted settings |
| Link.kt | Home Assistant WebSocket events and request lifecycle |
| Entities.kt | Applies `subscribe_entities` states and differences |
| Model.kt | Area resolution, state interpretation and allowed actions |
| HomeApp.kt | Connection lifecycle, pairing and per-TV preferences |
| Dashboard.kt, Details.kt, MainActivity.kt | Remote navigation, device controls and setup |
| Camera.kt, Rtc.kt | Camera playback and floating window |

## Contributing

Use the demo or a local test instance. Keep tests independent of real hardware. Include a D-pad test for UI changes. Never submit home URLs, credentials, snapshots, connection logs, entity exports or signing material.

## License

This is a source-available project for noncommercial use under [PolyForm Noncommercial 1.0.0](https://polyformproject.org/licenses/noncommercial/1.0.0). See [LICENSE](LICENSE). Commercial use requires separate permission. Third-party dependencies and the Gradle wrapper retain their respective licenses. See the [app notices](app/src/main/assets/NOTICE.txt).

HA Google TV is an independent community client. It is not affiliated with or endorsed by Home Assistant or Google.
