# Earbud Voice

Earbud Voice is a small Android app that opens ChatGPT’s published Voice shortcut when a Bluetooth headset sends an assistant command. Set the gesture in the headset’s companion app. On Soundcore C50i earbuds, a triple-press can be assigned to the voice assistant.

## Build

Open the project in Android Studio, or use JDK 17 with Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` to the SDK directory.

```sh
./gradlew :app:assembleDebug
```

The installable debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. For a release build, run `./gradlew :app:assembleRelease` and sign the APK with your own Android signing key. An in-place update requires the same signing identity as the installed app.

## Set up

1. Install ChatGPT and confirm that Voice works when opened manually.
2. Open **Earbud Voice → Choose default assistant** and temporarily select **Earbud Voice**.
3. Under **Choose destination**, select **Shortcut · Voice** and check that it shows as saved. You can then switch the default assistant back to ChatGPT.
4. Trigger the assistant gesture on the headset. If Android asks which app should handle the command, choose **Earbud Voice → Always**.

With no secure device lock configured, version 1.6 can wake the screen and ask Android to dismiss a swipe-only lock before opening Voice. On Xiaomi devices, **Show on Lock screen** may need to be enabled for Earbud Voice. A PIN, pattern or password can delay Voice until the phone is unlocked.

## Diagnostics and privacy

**Last assistant trigger** and **Last button test** report when a request arrived, whether the lock screen was showing, and the launch outcome. Confirm a conversation started by speaking and listening for the reply. Earbud Voice stores this metadata locally and requests no microphone or internet permission. The ChatGPT app handles the conversation.

## License

Earbud Voice is licensed under the [MIT License](LICENSE). The bundled Gradle wrapper is licensed under Apache 2.0.

The [Android app license notices](app/src/main/assets/LICENSES.txt) are also available alongside the APK on the [v1.6 release page](https://github.com/marubontan/earbud-voice/releases/tag/v1.6).
