# Swim Log Android client

An Android client for a swimmer's private Swim Log account. The initial client screens provide a dashboard and settings, plus optional one-way Health Connect import. It reads selected Health Connect workouts and measurements only after the user enables sync and grants Android read permissions. It does not write to Health Connect or use either Swim Log source repository as a build dependency.

## Build a phone-installable test APK

Install Android Studio with Android SDK Platform 36 and a Java 17 JDK. The checked-in Gradle wrapper pins Gradle 8.11.1; Android Gradle Plugin is 8.9.1. Then run:

```sh
./scripts/build-test-apk.sh
adb install -r dist/swimlog-health-connect-debug.apk
```

The script builds the debug variant signed with the local Android debug key and copies it to `dist/swimlog-health-connect-debug.apk`. It is for personal testing; it is not a Play Store or production package. `.gitignore` excludes `dist/`, local Gradle/Android files, and signing credentials. GitHub Actions also builds the debug APK and stores it as a short-lived workflow artifact for download; no token or health data is used in CI.

## Test connection

Open the app and select **Connect Swim Log**. On first connection, enter the HTTPS address of the main WordPress site where the Swim Log plugin is installed. The app opens that site in your browser; sign in there and authorize **Swim Log Android**. The site address is kept with the account connection and cleared when you disconnect. The app accepts only an HTTPS site origin, without credentials, a custom port, or a path. The app never asks for your WordPress password and does not require copying a token. It checks the returned OAuth state, exchanges the five-minute one-time PKCE code over HTTPS, and stores the owner-scoped app API token encrypted with an Android Keystore AES-GCM key. App backups are disabled. The short-lived PKCE verifier is encrypted on-device until the browser returns. Do not share sign-in screenshots or logs. The app never logs authorization codes, tokens, request bodies, or health values.

The app uses the fixed API client `swimlog_android_api` and callback `com.cmolnar65.swimlog:/oauth2redirect`. One account token grants the documented app API scopes for the owner's data and display preferences. Canceling or failing authorization leaves the current saved token in place. **Disconnect this device** removes its saved token; revoke the server token separately in Swim Log settings if you also want to invalidate it.

The dashboard shows private workout summaries, recent workouts, and the next planned workout. Tap the weekly summary card to switch between the current week and current calendar month; its week boundary follows the account's configured first day of the week. The Calendar tab shows a month or week grid, activity markers, and the selected date's workouts, plans, and events. Its date range follows the account's configured first day of the week. The Workouts tab lists recorded workout summaries for the latest 30 days loaded by the app. Settings includes a device-saved **Show Swim Only Recent Workouts** option that filters only the dashboard's recent-workouts list; summary totals are unchanged. Display-unit controls in Settings update the Swim Log account through `PATCH /me/preferences`.

Health Connect upload is not included in the initial account connection. In Settings, enable **Health Connect sync** to request the optional `health_connect:write` scope through incremental browser consent. This adds permission to the existing account token; it does not replace the token or its other scopes. After browser consent, Android asks separately for read permissions. Turning sync off cancels scheduled work and requests removal of only the Health Connect upload scope, preserving the Swim Log account. Background sync is a separate Android permission. If an older app version previously created a legacy Health Connect token, revoke that legacy token in Swim Log settings when migrating to the unified account connection.

The app asks for read access only to supported exercise sessions, distance, heart-rate samples, speed, total and active calories, elevation gain, floors climbed, step cadence, cycling cadence, power, weight, body fat, lean body mass, and blood pressure. It also reads session laps/segments. Step cadence uses Health Connect's steps permission, but the app does not read step totals. For routes, **Sync now** requests Health Connect's route-specific consent for each workout that needs it; denying a route does not block syncing other workout data. Route reads run only in the foreground. Background sync does not show route consent prompts and omits routes requiring consent. To sync periodically, enable Health Connect background read access; Android may defer scheduled work. Sync reads a rolling 30-day window, leaving the server's source-ID idempotency to protect against repeats. No older Health Connect history is requested.

The app omits unclassified exercise types, ambiguous distance associations, and ambiguous heart-rate associations. Pool swimming, open-water swimming, running, treadmill running, walking, cycling, hiking, and indoor rowing are explicitly classified. Stationary cycling and rowing-machine sessions are marked indoor; hiking has no indoor/outdoor environment, and generic cycling has no inferred environment. Distance can be associated across Health Connect source apps when its interval covers at least 90% of the workout and at least 80% of the shorter interval; non-overlapping contained segments from one source are summed only when they cover at least 90% of the workout. If supported totals from different sources differ by more than 15% of the larger total, distance is left blank. Within that tolerance the app selects one stable source total and never averages or adds totals across apps. Laps and exercise segments retain Health Connect's supplied intervals and lengths/types. Speed, cadence, and power samples are attached only when their timestamp identifies exactly one same-source workout. Energy, elevation gain, and floors are summed only from contained non-overlapping intervals from that workout's source. Conflicting or ambiguous metrics are omitted. The app does not infer activity from GPS, invent moving time, merge conflicting records, or convert Health Connect swim segments into normalized swim lengths or personal-best results. Denying a data-type permission excludes that type from future syncs. The server token determines the owner; the app sends no owner ID.

Before upload, the app suppresses strong mirrored workout candidates from different Health Connect sources when activity, environment, and heart-rate samples agree, distances are within 10% when both are present, and intervals overlap by at least 90% of the shorter session; the shorter session must also be at least 80% as long as the longer one. Missing distance is treated as unknown, not as a mismatch, and a mapped distance is preferred when selecting the retained copy. Same-source records and candidates with conflicting measured content remain separate. The sync summary reports how many mirrored copies were skipped.

## Build and test checks

```sh
./gradlew --no-daemon testDebugUnitTest
./gradlew --no-daemon assembleDebug
```

GitHub Actions runs both checks and uploads only the debug APK. There is no real-device or end-to-end Health Connect test in CI. Use synthetic test records and the Swim Log test account for acceptance; do not use private health records as test fixtures.
