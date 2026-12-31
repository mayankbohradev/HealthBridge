# HealthBridge guide

[Start with the installation steps](../README.md#start-here) · [Tools and reports](#use-the-data) · [Connection problems](#correct-a-problem) · [Updates](#update-or-remove-access)

## Preview the cards

You can try all 71 cards without a phone, an AI account, or Cloudflare.

1. Download the [source ZIP](https://github.com/mayankbohradev/HealthBridge/archive/refs/heads/main.zip). Extract the files.
2. Install [Node.js 24](https://nodejs.org/en/download).
3. Open a terminal in the folder that contains `gateway`.
4. Run these commands.

```sh
cd gateway
npm ci
npm run preview
```

5. In your browser, open the file `preview.html` inside `gateway`.
6. Select a tool. Try a date or a point on a chart.

The preview uses sample data only. It does not test a connection to your phone.

## Test Samsung Health access

Samsung limits developer mode to development and debugging.
For a local test of your own build, check [Samsung’s developer instructions](https://developer.samsung.com/health/data/guide/developer-mode.html).
Use **Developer Mode for Data Read** for this test. HealthBridge writes meals to Health Connect.
Samsung requires [registration of your app and certificate](https://developer.samsung.com/health/data/guide/app-verification.html) before public distribution.

Use [Samsung Health 6.30.2 or later](https://developer.samsung.com/health/data/overview.html).
For extra measurements, check the [Health Connect requirements](https://developer.android.com/health-and-fitness/health-connect/get-started).
A permission cannot create measurements that your phone or wearable did not record.

[Return to the phone permissions](../README.md#give-the-app-access).

## Connect a local client

For local access, you need an app that supports MCP over **Streamable HTTP**.
You do not need Cloudflare. The ChatGPT and Claude connections in the README use a [remote address](../README.md#prepare-the-gateway).

1. [Prepare the phone](../README.md#prepare-the-phone).
2. [Get the source](../README.md#get-the-source). Leave `gateway/target.properties` absent for local access only.
3. [Build the app](../README.md#build-the-app).
4. [Choose the phone permissions and start the server](../README.md#give-the-app-access).

> [!WARNING]
> Keep the local token private. A local client with the token can read records and write meals.
> Do not forward port 8080 through a router.

1. For a computer, keep the phone on USB. Run `adb forward tcp:8080 tcp:8080` in a terminal with [Platform-Tools](https://developer.android.com/tools/releases/platform-tools).
2. For a client on the same phone, skip the USB command.
3. In HealthBridge, open **Local access**. Copy the **Bearer token**.
4. In the client, select **Streamable HTTP**.
5. Enter `http://127.0.0.1:8080/mcp` as the server address.
6. Paste the token into the secure bearer field.
7. If the client requires a header instead, set `Authorization` to `Bearer <token>`. Replace `<token>` with your token.
8. [Test the connection](../README.md#check-the-connection).
9. After a USB session, run `adb forward --remove tcp:8080`.

Leave **Allow unencrypted Wi-Fi** off for phone and USB use.
If you enable it, the app shows the Wi-Fi address. HTTP can expose your token and results to the network.

## Other MCP clients

1. [Pair the phone](../README.md#pair-the-phone).
2. In **Manage agents**, select your client or **Other**. Use a separate entry for each client.
3. Select **Create read-only key**.
4. In the client, select **Streamable HTTP**.
5. Paste the HTTPS address from **Connection details → Copy URL**. It ends in `/mcp`.
6. For OAuth with automatic registration, [approve the connection](../README.md#approve-the-connection).
7. For bearer authentication, tap **Copy agent key** on the phone. Paste it into the secure bearer field only.
8. If a header is necessary, use `Authorization` with the value `Bearer <agent key>`. Replace `<agent key>` with the key.
9. If the client has no secure field, stop.

## Optional access

[Read the instructions for actions](../README.md#permit-changes) before you give an agent write access.
A remote read-only connection lists 64 tools. An agent with write access can use seven additional actions.

- Meals use `log_nutrition` and `delete_nutrition_log`.
- Wellness entries use `log_caffeine_event`, `log_daily_check_in`, `log_workout_rpe`, `save_beverage_profile`, and `log_caffeine_free_day`.

**Clinical measurements** gives connected clients access to the selected measurements.
The phone controls **Share profile and GPS** and **Samsung food history** separately for each remote agent.
Local HTTP clients cannot use those two permissions.

## Use the data

| Task | Tool | Result |
| --- | --- | --- |
| Check available data | `get_metric_availability` | Source access and coverage |
| Check a day or week | `get_daily_summary` or `get_weekly_summary` | Health measurements and Health Connect meals |
| Examine sleep | `get_sleep_analysis` | Sleep by date and available stages |
| Examine a workout | `get_training_sessions` | Duration, pulse coverage, and available load |
| Check a meal | `get_meal` or `get_meal_diary` | Records from Health Connect |
| Calculate a report | `compute_wellness_report` | A report with an algorithm version |
| Read a report | `get_wellness_report` | A previous result from the phone |

Open **Remote access → MCP tools** for the full list and inputs.
The phone stores wellness reports and manual wellness entries in encrypted storage.
The calculations support wellness use only.
Do not use the results for diagnosis or treatment.

### Track caffeine

1. Enable read and write access to Health Connect nutrition.
2. Ask your client to preview the meal or drink with `get_meal_preview`.
3. Give the serving size and the time of consumption, if known.
4. Check the amount and the source of the caffeine value.
5. For a label value, give `caffeine_mg` for the full serving.
6. For your own estimate, also set `caffeine_estimated` to `true`.
7. Ask the client to save the meal once with `log_nutrition`.
8. Use one `entry_id` for each serving. Use the same ID for each retry.
9. Check `get_caffeine_events`. Do not log a second dose for the same drink.

HealthBridge stores caffeine in the Health Connect nutrition record.
It checks for caffeine when you use HealthBridge to save food or a drink.
It does not change existing records or monitor other apps.
An explicit amount has priority over a saved recipe.
A matching recipe has priority over a standard estimate.
Give `consumed_at` with the UTC offset for the actual time.
Without this value, the app marks the time as approximate.
An unknown amount stays unknown.
For a mixture, supply the total caffeine or log each drink separately.

| Task | Tool |
| --- | --- |
| Save a recipe and the amount per serving on the phone | `save_beverage_profile` |
| Check saved recipes | `get_beverage_profiles` |
| Confirm a day without caffeine | `log_caffeine_free_day` |
| Check for missing or conflicting records | `get_caffeine_data_quality` |
| Compare three cutoffs for one more serving | `get_caffeine_window` |
| Estimate the amount now and at bedtime | `get_caffeine_remaining` |
| Examine estimated amounts over time | `get_caffeine_timeline` |
| Test a dose without saving it | `simulate_caffeine_intake` |
| Compare sleep times with your goals | `get_circadian_schedule` |
| Compare intake with subsequent sleep | `get_caffeine_sleep_analysis` |
| Check for patterns in your sleep records | `get_caffeine_sensitivity` |
| Show the recorded forecast and the personalized preview | `get_bedtime_forecast` |
| Compare past estimates and score saved forecasts | `get_prediction_accuracy` |

Approve each recipe or caffeine-free entry on the phone.
To correct a recipe, save it with the same name.
For a full day without caffeine, confirm the date after midnight.
A confirmation for today expires at midnight.
Use `clear` to remove an incorrect confirmation.
Missing days do not count as caffeine-free days.

The timing model uses a bedtime goal and up to 14 recent sleep records.
It needs at least 10 nights in 14 days to use the median bedtime.
The default cutoff is nine hours before bedtime for 100 mg.
Each doubling above 100 mg adds one model half-life to this interval.
This rule is an estimate for planning.
The model assumes immediate absorption and a five-hour half-life by default.
The range shows the effect of different assumptions.
It does not give a probability or a safe dose.

#### Compare the three caffeine cutoffs

1. Set your bedtime goal in Samsung Health or in the HealthBridge settings.
2. Give HealthBridge read access to sleep and Health Connect nutrition.
3. Set up daily bedtime forecasts. Keep the MCP server on.
4. Log each drink once. Supply the time of intake. Use the label if you know the amount.
5. Select **Check caffeine** on the phone for a 100 mg serving.
6. For a different serving, ask your assistant to use `get_caffeine_window` with the amount in milligrams.
7. Read the **Personalized cutoff** first. Check the date if the cutoff is before midnight.

| Cutoff | How the phone calculates it |
| --- | --- |
| Goal | Use the bedtime goal and the amount in the proposed serving. |
| Forecast | Use the latest saved forecast for this evening. A dash means no forecast is available. |
| Personalized | Use the earliest available goal, usual bedtime or forecast. Include earlier drinks and any learned adjustment. |

The default serving is 100 mg. The personalized cutoff can equal the goal cutoff.
A later forecast cannot extend the goal cutoff.
If earlier drinks use all the reference amount, the card shows no additional window.
If intake is unknown, the estimate uses timing and any learned adjustment.
A fresh wellness report includes all three times under `caffeineWindow.cutoffs`.
The field `cutoff` gives the personalized time. A saved report keeps its original result.

#### Automatic learning

The phone checks for new sleep results from 14:00 local time. You do not need to open a chat.
It pairs the saved forecast with recorded sleep and intake between waking and sleep.
It compares earlier intake or confirmed caffeine-free days with later intake.
The later group starts nine hours before the original sleep estimate from recent history.
An estimated amount can count. An estimated time, a conflicting record or an unknown day cannot count.

A preview needs seven paired nights, with at least three in each group.
The phone uses the latest 28 paired nights in 90 days.
Each block of 14 needs at least four nights in each group.
Both blocks must show later sleep onset or both must show shorter sleep by at least 15 minutes.
The smaller difference sets the adjustment in 15-minute steps, up to 90 minutes earlier.
If the pattern stops, the phone removes the adjustment.
The phone stores the comparison data in its encrypted local store.
Turn off **Daily bedtime forecasts** to stop learning and use timing without this adjustment.
The model cannot measure your caffeine half-life or show cause and effect.

The separate sleep comparison in `get_caffeine_sleep_analysis` needs seven nights in each group.
It cannot show that caffeine caused a change in sleep.
The accuracy test uses up to 90 wake dates.
It compares each prediction with the recorded bedtime within 30 minutes.
Only earlier nights contribute to each prediction.
This test does not measure caffeine clearance or predict an individual response.

### Background power use

Keep the MCP server on for remote access and automatic forecasts.
The server lets the CPU sleep between requests. It does not keep Wi-Fi in high-performance mode.
HealthBridge uses short CPU wake locks for active requests, forecasts and caffeine calculations.
It releases each lock when the work ends. Each lock also has a time limit of 65 seconds or less.

If the phone loses its network connection, HealthBridge waits for a network before it reconnects.
Android can delay network access during deep sleep. Retry a remote request after the phone reconnects.
The phone schedules bedtime forecasts separately. They do not need a network connection.

### Set up daily bedtime forecasts

1. Give HealthBridge permission to read sleep data from Samsung Health.
2. Start the MCP server in HealthBridge.
3. Open **Bedtime** and turn on **Daily bedtime forecasts**.
4. If shown, select **Allow alarms and reminders**. Enable this permission for HealthBridge. Return to the app.
5. Select **Test forecast alarms**. Lock the phone. The six checks start after one minute. Allow time for them to finish.
6. Open **Bedtime** and check the test result. The test runs all six forecasts together. It discards the predictions.
7. To include screen activity, select **Usage access**. Allow HealthBridge in Android Settings. Return to HealthBridge.
8. To add a plan, select **Today’s sleep plan**. Enter local times, sleepiness or the Bedtime mode setting.
9. Select **Save plan**. The plan applies to the next forecast on the same day.
10. Keep the server on. Ask your connected assistant to show tonight’s bedtime forecast.
11. After the next sleep sync, ask for prediction accuracy. Compare each time separately.

The phone checks at 08:00, 14:00, 18:00, 21:00, 22:00 and 23:00 local time.
Each check uses a separate Android alarm. These alarms can wake HealthBridge when the phone is locked.
They do not ring or turn on the display.
HealthBridge sets the alarms again after a clock or time zone change.
Without exact alarm access, a backup alarm can wake the running server. Android can delay it.
If a forecast fails, HealthBridge can request one extra wake-up in that time slot.
If you revoke access, Android stops the app and cancels its alarms.
Open HealthBridge, allow alarms and start the server again.
After a restart, unlock the phone once. An alarm can start the server again with its previous network settings.
To cancel all six alarms, stop the server in HealthBridge or turn off daily forecasts.
If you select **Stop** in Android's **Active apps**, start the server manually to resume.
After an app update, check that the server is on.
On Android 14 and later, HealthBridge can resume an active server if you allowed exact alarms.
Some phones stop the app during installation. In that case, start the server again.
After a force stop, open HealthBridge and start the server again.
A forecast cannot make a watch sync earlier. Check Samsung Health if sleep data is missing.
If the service starts late, it records only the current time slot. It uses the actual issue time.
A request to read the forecast cannot create or replace a saved forecast.

The initial forecast combines the median bedtimes for 7 and 28 days.
It needs 10 overnight sleeps in 28 days, including three in the last week.
The model can join sleep periods with gaps of up to 30 minutes.
It excludes daytime starts and requires at least three hours of overnight sleep.
These limits can exclude valid short nights and shift work.

The preview can use wake history, your next alarm, a sleep plan and recent phone activity.
It can also use naps, estimated caffeine, evening meals, workouts and daily check-ins.
Enter Bedtime mode yourself. The app does not read Samsung Modes.
Android usage access is optional. HealthBridge processes up to two hours of activity on the phone.
It discards app names and individual events. Connected clients can see the forecast and the factors that affected it.

After seven scored nights for a time slot, the preview can correct a consistent timing error.
The preview must get more hits with no increase in mean absolute error in each of two consecutive 14-night groups.
Only then can it replace the initial method for that time slot. The same rule applies to a switch back.

Scoring starts at 14:00 on the next day. A hit is within 30 minutes of the recorded sleep start.
A missing record can remain pending for three days. Forecasts issued after sleep started do not count.
The phone keeps encrypted records for up to 180 past nights. Turn off daily forecasts to stop collection.
To revoke usage access, select **Usage access** and turn off HealthBridge in Android Settings.

Historical tests use earlier sleep records. The comparison uses the same eligible nights for each method.
The original 14-day test has a separate set of nights.
Accuracy targets are goals. A later forecast cannot extend the personalized cutoff past the goal cutoff.

#### Compare the evening forecast with the next sleep

Use `get_prediction_accuracy` with its default inputs in both reports.
Read `prospective.eveningReport` in the evening and `prospective.previousEvening` the next day.
These fields use the last saved forecast by 21:30 phone time. An earlier query uses only records available then.
A positive `differenceMinutes` means sleep started later than predicted. A negative value means sleep started earlier.
Use `within30` for the result. A provisional comparison does not change the saved score.
If the morning comparison is pending, check again in the evening.
Do not use a historical test row or a personalized preview in place of the saved forecast.

### Prevent duplicate meals

1. Use `nutrition.totals` once for the selected period.
2. Do not add the meal rows or the daily rows to these totals.
3. Keep Samsung food history separate.
4. For each meal, include fiber in grams and sodium in milligrams when available.
5. Identify estimates in the meal description.
6. If a value is unknown, do not enter zero.
7. If a write times out, check `get_meal_diary` before you repeat the request.

The ChatGPT agent requires both nutrient values for a meal write.

An incomplete total includes only the available values.
A missing value does not mean zero.
Health Connect confirms each successful meal write.
Samsung Health controls the subsequent import.

### Connect a read-only REST client

1. Create a dedicated read-only agent in **Manage agents**.
2. Import `gateway/HealthBridge.local.json` from the [gateway configuration](../README.md#prepare-the-gateway).
3. Check the server address in the client.
4. Enter the agent key in the secure bearer field.
5. Select one of the five GET paths.

The paths are `/v1/summary`, `/v1/sleep`, `/v1/workouts`, `/v1/body`, and `/v1/vitals`.
The [public schema](../HealthBridge-read-only.openapi.json) contains an inactive example address.

## Build from a terminal

For the visual procedure, see [Build the app](../README.md#build-the-app).
The commands below use Bash on macOS or Linux. Start each procedure in the main project folder.
You can use [Git](https://git-scm.com/downloads) instead of the ZIP file.

```bash
git clone https://github.com/mayankbohradev/HealthBridge.git
cd HealthBridge
```

1. Install a Java Development Kit (JDK) for Java 17.
2. [Install the Android tools and Samsung library](../README.md#get-the-source). Keep the Samsung notices with your copy.
3. In **SDK Manager**, note the **Android SDK Location**.
4. For remote access, [configure Cloudflare](../README.md#prepare-the-gateway) before the build. Return to the project folder.
5. Keep the configuration private. On macOS or Linux, run `chmod 600 gateway/target.properties` if the file exists.
6. Enable [USB debugging](https://developer.android.com/studio/run/device). Connect your phone to the computer.
7. Run these commands. At each prompt, type the full folder path without quotation marks.

```bash
read -r -p "JDK 17 directory: " JAVA_HOME
read -r -p "Android SDK directory: " ANDROID_HOME
export JAVA_HOME ANDROID_HOME
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
java -version
adb devices
```

8. Check that Java reports version 17. Check that only the intended phone has the status `device`.
9. Run the build, tests, and Android lint.

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest lintDebug
```

10. Check for `BUILD SUCCESSFUL`. Run `./gradlew installDebug`.
11. [Grant phone permissions](../README.md#give-the-app-access).
12. For remote access, [pair the phone](../README.md#pair-the-phone) and [connect the client](../README.md#connect-your-ai-account).

The project uses Gradle 9.4.1 and targets Android API 35.
The build puts the APK in `app/build/outputs/apk/debug/app-debug.apk`.
Only the public Worker address goes into the app. The account ID and namespace ID stay on the computer.

### Gateway checks

Use one Worker per phone. The configuration supplies the Durable Object and its first migration.
The deployment script uses the Wrangler profile `healthbridge-selfhost`.
For Bash on macOS or Linux, use `npx wrangler auth create healthbridge-selfhost --env-file /dev/null` to ignore local environment files.
Run the gateway commands from the `gateway` folder.

- `npm run configure` checks your account and the [Workers subdomain](https://developers.cloudflare.com/api/workers/subdomains/methods/get/).
  It also creates `HealthBridge.local.json` for OpenAPI clients.
- After you create `pairing.txt`, run `chmod 600 pairing.txt` on macOS or Linux.
- `npm run deploy -- --check` checks the account, Worker address, configuration, and pairing ID format.
- `npm run deploy -- --dry-run` prepares the Worker without publication.
- `npm run deploy` publishes the Worker. Use only the Worker name that you reserved for this phone.
- `/health` checks the Worker. **Connected** confirms a tool list request through the gateway.
  The pairing ID cannot authorize an AI client.

## Test the source

The Android tests use synthetic data.
The local Worker uses port 8799 on the computer.
The gateway tests use a local Worker and a simulated phone.
Do not deploy the test configuration.

1. In one terminal, start the local Worker.

```bash
cd gateway
npm ci
npm run dev
```

2. In a second terminal, run the gateway tests.

```bash
cd gateway
npm test
```

3. For the card tests, install Google Chrome.
4. In the second terminal, run `npm run test:ui`.
5. Check for zero failures.
6. In the first terminal, press **Ctrl+C** to stop the Worker.

## Correct a problem

| Condition | Action |
| --- | --- |
| The build cannot find the Samsung SDK | Check the AAR name and the `app/libs/` directory. |
| Android reports an incompatible signature | Use the original key for the build. Keep the current app on the phone. |
| Samsung Health denies access | Check [test access](#test-samsung-health-access) and the permissions for your build. |
| The app shows **Local access only** | Configure the gateway before you build the APK again. |
| The Worker address differs from the phone address | Correct `origin`. Rebuild the app. Pair the phone again. |
| The tunnel cannot connect | Check the network, server switch, Worker address, and pairing ID. |
| The server stops after a restart | Open HealthBridge. Switch **MCP server** on again. |
| The client reports HTTP 401 | Check the agent key or repeat the OAuth procedure. |
| The client reports HTTP 403 | Check the agent permissions and the OAuth scopes. |
| The client reports HTTP 503 | Check that the phone shows **Connected**. |
| A card does not appear | Refresh the tools in the client. Start a new request. |
| A measurement is missing | Check app permissions and source records for the selected dates. |

## Update or remove access

> [!CAUTION]
> Keep your original Android signing key and app data. Do not uninstall HealthBridge for an update.
> If you remove the app, you lose local keys, pairing data, and stored reports.

1. Use the original computer. Sign in to the same user account.
2. Keep a private copy of your old project, signing key, and Worker version.
3. For a Git installation, run `git pull --ff-only` in the project folder. If Git reports a conflict, stop.
4. For a ZIP installation, extract the [new source](https://github.com/mayankbohradev/HealthBridge/archive/refs/heads/main.zip) into a new folder.
5. For a new folder, copy the required Samsung library into `app/libs`.
6. For remote access, keep your original `gateway/target.properties` and `gateway/pairing.txt` in the new project.
7. For remote access, run `npm ci` and `npm run configure` inside the updated `gateway` folder.
8. [Build and install the update](../README.md#build-the-app) with your original key.
9. For remote access, check that the phone shows the same pairing ID.
10. For remote access, [repeat both deployment checks](#gateway-checks). Update only your existing HealthBridge Worker with `npm run deploy`.
11. Start **MCP server**. For remote access, check **Encrypted tunnel**.
12. Refresh the tools in each client. [Repeat the preview test](../README.md#check-the-connection).

If the gateway update fails, turn off **Encrypted tunnel**.
In Cloudflare, open the Worker deployment history. Restore the last compatible version before you reconnect the phone.

| Purpose | Action |
| --- | --- |
| Stop remote access | Turn off **Encrypted tunnel**. |
| Stop both connections | Turn off **MCP server**. |
| Remove one agent | In **Manage agents**, select the agent. Tap **Revoke**. Confirm the request. Disconnect the client. |
| Replace the local token | Select **Local access → Regenerate**. Update each local client. |
| Remove health permissions | Remove HealthBridge access in Samsung Health and Health Connect. |
| Remove USB access | Disconnect the cable. Disable USB debugging. |

To retire the gateway, revoke all agents first.
Remove the dedicated Worker from your Cloudflare account.
Remove the dedicated KV namespace only if no other service needs it.
These steps cannot remove data that a client already received.

## Protect private information

```mermaid
flowchart TD
    S[Samsung Health] -->|Read| P[HealthBridge on Android]
    P <-->|Meals| H[Health Connect]
    P <-->|Local HTTP| L[Local client]
    P <-->|Encrypted connection| W[Your Cloudflare Worker]
    W <-->|HTTPS| C[Your AI assistant]
    W <-->|Access records| K[Workers KV]
```

Cloudflare processes credentials, requests, and results at the gateway.
The Worker keeps OAuth registrations, grants, and tokens in Workers KV.
The relay keeps health results in memory during a request.
The configuration disables Worker logs and preview addresses.
Cloudflare can keep service metadata. Your AI provider can retain the information it receives.

Keep `gateway/target.properties`, `gateway/pairing.txt`, keys, and personal schemas outside Git.
Before each commit, examine `git diff --cached`.
Use sample data in tests and issue reports.
Do not attach health records, logs, personal screenshots, or SDK files.

[Return to the README](../README.md)
