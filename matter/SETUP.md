# Pair Slide Local to Google Home over Matter

This developer build hosts one saved Slide motor as a Matter Window Covering on the Android phone. The host phone must stay on the curtain's Wi-Fi and keep the Matter service running. The Nest hub and host need local IPv6 and multicast discovery. A second phone can use the Google Home tile through the shared household.

1. In the [Google Home Developer Console](https://console.home.google.com/), create a Matter integration using the Google account that will pair the device. Enter test VID `0xFFF1` and PID `0x8001`. These match the native server and its development attestation certificate. Update any integration created with PID `0x8003`.
2. Install the Matter APK on an ARM64 phone running Android 13 or later. If Android rejects the update because the previous build was signed with a different key, record your curtain's settings before uninstalling it or use a second phone. Uninstalling clears saved curtains and the Matter pairing on that phone.
3. Add the motor in Slide Local and confirm that Open, Close and the slider work on Wi-Fi. Open **Google Home (Matter)**, select the motor, and tap **Start Matter**. Copy the displayed pairing code.
4. On the host phone, tap **Add to Google Home** to send the full Matter setup payload to Android. On a second phone, open Google Home and choose **Set up a different device → Matter-enabled device** if Google Home suggests a nearby device. Scan the current QR code shown below the manual code. Use the same Wi-Fi and Google account as your Matter hub. Each new Matter session generates a fresh setup code.
5. Assign the curtain to a room. Test Open, Close and 40% from the device tile, then repeat with the host's screen locked. Google voice commands depend on Google's voice service.

Test credentials and Google Home behavior must be verified on the target phone and Nest hub. The host generates a fresh PIN and discriminator each time Matter starts. Keep the pairing code within the household.
