# Slide Local for Android

A Kotlin and Jetpack Compose controller for Wi-Fi-connected Slide curtain motors. The Android app communicates directly with each motor on its private IPv4 address. A Home Assistant installation is optional.

## Build and install

1. Open this directory in Android Studio with Android Gradle Plugin 8.10 support. Select JDK 17 for Gradle and install Android SDK Platform 36 in SDK Manager. Allow Gradle to download its dependencies on the first build.
2. Connect an Android 13 or later phone, enable USB debugging, and approve the computer on the phone.
3. Select the app configuration and press Run. Alternatively run `.\gradlew.bat :app:installDebug` from PowerShell. Use `:app:assembleDebug` to produce `app/build/outputs/apk/debug/app-debug.apk`.
4. Join the home LAN. The phone may use a different Wi-Fi band from the motor if both can reach each other. Guest client isolation can block traffic.

## Connect a curtain

1. Start with the motor mounted according to its installation guide and connected to the home 2.4 GHz network. Keep existing Wi-Fi settings. The MVP cannot provision a factory-reset motor from its setup access point. If replacing a router, reusing the previously configured SSID, security mode and password is one way to let the motor reconnect.
2. If local mode is already active, proceed. Otherwise briefly press reset twice. Five fast flashes indicate local mode. Two slow flashes indicate cloud mode. Allow about 20 seconds to restart.
3. In **Add curtain**, enter a room name. Select a discovered Slide if listed, or find Slide/Espressif in your router’s DHCP leases and enter its IP. A DHCP reservation keeps the address stable. Discovery looks for named HTTP and HomeKit advertisements and depends on firmware and multicast availability.
4. Enter the eight-character device code for Digest firmware. Firmware accepting unauthenticated local requests can use an empty code. Press **Connect**. Adding the same motor again updates its address and name.
5. Select the panel arrangement. Left and Right describe the side where fabric stacks. Center describes a center-opening pair. This guides the preview. The installed rail hardware determines the physical arrangement.
6. Keep the track clear, tap **Calibrate travel** and confirm. Observe the motor learning its limits. The app acknowledges the request and shows the latest reported position. Once travel ends, test Open and Close, enabling inversion if the endpoints are reversed. Check a midpoint. Existing calibrated motors can skip recalibration.
7. Add other motors and repeat on other phones. Store the same inversion preference on each controller. The motion calibration belongs to the motor. Power-cycle once and check endpoints to confirm retention on your revision. The app does not set motor-current thresholds or rewrite firmware.
8. For a useful acceptance check, command 35% on one phone and watch the other phone while the curtain moves. Try Stop during normal travel. Repeat with the router's WAN disconnected and its Wi-Fi still on. Test group commands with one motor unplugged to check per-motor feedback.

## Google Home with the 0.3 phone relay

For one curtain tile shared by two phones, follow the [subscription-free Google Home setup](relay/SETUP.md). The remote coordinator uses HTTPS and can run outside the curtain network.

## Optional Home Assistant route

1. Run Home Assistant on an always-on machine on the motor LAN. Open Settings → Devices & services → Add integration → Slide Local.
2. Add each motor using its IP and code when required. Test the cover's Open, Close, Stop and percentage commands. Match the integration's **Invert position** option to the physical direction.
3. In Home Assistant's voice assistant settings connect Google Home using the hosted Home Assistant Link subscription, then expose the curtain cover entities. In Google Home, link the Home Assistant service via Works with Google Home and assign each curtain to its room.
4. Test “Open the bedroom curtains halfway” and verify the resulting percentage in Android. Google account linking and voice services need internet. The Android app and Home Assistant’s local motor commands can run during a WAN outage. Free self-managed Google linking requires a Google developer project and an externally reachable HTTPS Home Assistant instance.

## Implementation

- `SlideApi.kt` handles local IPv4 validation, identity, status, position commands and the Digest challenge.
- `Curtains.kt` holds encrypted device profiles, per-motor results and foreground polling state. Commands are serialized per motor on this phone. Separate motors can receive group commands concurrently. Other controllers can issue subsequent commands independently.
- `Discovery.kt` suggests local service advertisements. Connecting verifies the Slide response before saving.
- `MainActivity.kt` provides dashboard, setup, calibration confirmation, help and a visual position slider. Raw stock position 0 is open and 1 is closed. The display reverses that scale by default and applies inversion symmetrically. Dragging previews a target; releasing sends one command. Polling reads measured/reported state after commands.

## References

[Slide Local integration](https://www.home-assistant.io/integrations/slide_local/) · [Stock RPC examples](https://vdbrink.github.io/projects/slide_smart_curtains) · [Local reference client](https://github.com/ualex73/goslide-api/blob/master/goslideapi/goslideapi.py) · [SLD_PRO setup notes](https://www.robbshop.nl/media/55/cf/3d/1718151031/SLD_PRO_download_4.pdf) · [Google Home linking](https://www.home-assistant.io/integrations/google_assistant/)
