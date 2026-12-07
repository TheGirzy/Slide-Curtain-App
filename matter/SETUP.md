# Pair Slide Local to Google Home over Matter

This developer build hosts one saved Slide motor as a Matter Window Covering on the Android phone. The host phone must stay on the curtain's Wi-Fi and keep the Matter service running. The Nest hub and host need local IPv6 and multicast discovery. A second phone can use the Google Home tile through the shared household.

1. In the [Google Home Developer Console](https://console.home.google.com/), create a Matter integration using the Google account that will pair the device. Enter test VID `0xFFF1` and PID `0x8003`. These match the Android Matter SDK test identity. Save the integration.
2. Install the Matter APK. A GitHub Actions debug APK uses a different signing key from the previous locally built APK. Use a separate test phone to keep your current installation and saved curtain settings.
3. Add the motor in Slide Local and confirm that Open, Close and the slider work on Wi-Fi. Open **Google Home (Matter)**, select the motor, and tap **Start Matter**. Copy the displayed pairing code.
4. In Google Home, select your household and tap **Add → Device → Matter-enabled device → Set up without QR code**. Enter the pairing code. If same-phone pairing cannot discover the accessory, try Google Home on a second phone signed in with the developer account on the same network.
5. Assign the curtain to a room. Test Open, Close and 40% from the device tile, then repeat with the host's screen locked. Google voice commands depend on Google's voice service.

Test credentials and Google Home behavior must be verified on the target phone and Nest hub. This developer build uses a generated PIN and saves the pairing identity on the host. The pairing code is sensitive and should stay in the household.
