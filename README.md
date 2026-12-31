# HealthBridge

**Version 4.5.3** · Android 10 or later · 71 MCP tools

**Ask ChatGPT or Claude about your Samsung Health records.**
Check your sleep and workouts, or preview a meal before you save it to Health Connect.

[Preview all 71 cards](#preview-the-cards) · [Install on Android](#prepare-the-phone) · [Connect ChatGPT](#chatgpt) · [Connect Claude](#claude)

![Android access controls beside a seven-day sleep chart and a daily summary with activity and meal totals.](docs/images/overview.png)

Your Android phone runs a Model Context Protocol (MCP) server.
You control which clients can read records or save meals.
HealthBridge has **64 read tools** and **7 actions**.

Clients that support MCP Apps show interactive cards.
Other clients get structured data.
All screenshots use sample data.

<details>
<summary><strong>Heart rate</strong> · Show my heart rate for the last seven days.</summary>

Select a day on the chart to see the lowest and highest heart rates for that day.

![Android date options beside a chart with seven daily averages and the pulse range for one day.](docs/images/heart-rate.png)

</details>

<details>
<summary><strong>Meal diary</strong> · What did I eat today? Include fiber and sodium.</summary>

The meal diary uses Health Connect records only.
Select a meal to see its nutrients.

![The Android meal diary tool beside a card with two meals, 13 g of fiber, and 435 mg of sodium.](docs/images/meal-diary.png)

</details>

**Build the Samsung Health app from source.**
[Get the source](#get-the-source) and [build the APK](#build-the-app) with your copy of the Samsung Health Data SDK.
Use [Samsung developer mode](https://developer.samsung.com/health/data/guide/developer-mode.html) only to test your build.
Before public distribution, [register the package and signing certificate with Samsung](https://developer.samsung.com/health/data/guide/app-verification.html).

## Select a connection

| Purpose | Requirements | Procedure |
| --- | --- | --- |
| Examine all 71 cards with sample data | Node.js 24 | [Preview the cards](#preview-the-cards) |
| Use a local client on the phone or a computer | Android phone and development tools | [Prepare the phone](#prepare-the-phone), then [build the app](#build-the-app) |
| Use ChatGPT, Claude, or another remote client | Android phone, development tools, Cloudflare account, and client account | [Prepare the phone](#prepare-the-phone), then [prepare the gateway](#prepare-the-gateway) |

The remote connection needs one Worker and one phone.
The phone starts the connection.
After installation, the phone can operate without the computer.

```mermaid
flowchart LR
    S[Samsung Health] -->|Read| P[HealthBridge on Android]
    P <-->|Meals| H[Health Connect]
    P <-->|Local HTTP| L[Local client]
    P <-->|Encrypted WebSocket| W[Your Cloudflare Worker]
    W <-->|HTTPS| C[Remote client]
    W <-->|OAuth data| K[Workers KV]
```

**WARNING**

Use a private account for each connection.
A client with access can send health data to its provider.
The provider can keep the data.

Cloudflare processes credentials, requests, and results at the gateway.
The Worker keeps OAuth registrations, grants, and tokens in Workers KV.
The relay keeps health results in memory during a request.
The configuration disables Worker logs and preview addresses.
Cloudflare can keep service metadata.

## Get the source

The commands use Bash on macOS or Linux.
Start each procedure in the main project directory.

1. Install [Git](https://git-scm.com/downloads).
2. On the GitHub repository page, select **Code**.
3. Copy the HTTPS address.
4. In a terminal, enter the commands below.
5. At the prompt, paste the address.

```bash
read -r -p "Repository URL: " repository
git clone "$repository" HealthBridge
cd HealthBridge
```

## Preview the cards

This procedure uses synthetic data.
It needs no phone or Cloudflare account.

1. Install [Node.js 24](https://nodejs.org/en/download).
2. Run these commands.

```bash
cd gateway
npm ci
npm run preview
```

3. Open `gateway/preview.html` from the project directory in a browser.
4. Select a tool.
5. Select a date or a chart point to see the details.

## Prepare the phone

1. Use a phone with Android 10 or later.
2. Install or update [Samsung Health](https://developer.samsung.com/health/data/overview.html) to version 6.30.2 or later.
3. Open Samsung Health.
4. Complete the account and device instructions in the app.
5. For a development test, follow [Samsung's instructions for data reads](https://developer.samsung.com/health/data/guide/developer-mode.html).
6. Check that **Developer Mode for Data Read** is on.
7. For Android 10 through 13, install [Health Connect](https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata).
8. For Android 14 or later, open **Health Connect** in Settings.
9. In **App permissions**, select Samsung Health.
10. Give Samsung Health write access only to data types that you want to import.
11. For watch data, pair the watch with the phone.
12. Open Samsung Health to synchronize the records.
13. Follow the [Android instructions for USB debugging](https://developer.android.com/studio/run/device).
14. Connect the phone to the computer with a USB data cable.
15. Unlock the phone.
16. Accept the USB authorization request only for your computer.

Android developer options and Samsung Health developer mode have different functions.
USB debugging permits installation.
Samsung Health controls access to its records.
See the [Health Connect requirements](https://developer.android.com/health-and-fitness/health-connect/get-started).

For local access only, go to [Build the app](#build-the-app).

## Prepare the gateway

Skip this procedure for local access.
Cloudflare can charge for use of its services.
Check the [Workers prices](https://developers.cloudflare.com/workers/platform/pricing/) first.

### Create the Cloudflare resources

1. Create or open your account in the [Cloudflare dashboard](https://dash.cloudflare.com/).
2. Select the account for HealthBridge.
3. Copy the **Account ID** to a private location.
4. Open **Workers & Pages**.
5. If necessary, register a [workers.dev subdomain](https://developers.cloudflare.com/workers/configuration/routing/workers-dev/).
6. Record the subdomain.
7. Select a new Worker name that no other Worker in this account uses.
8. Use lowercase letters, digits, and internal hyphens for the name.
9. Open **Workers KV** in the dashboard.
10. [Create a namespace](https://developers.cloudflare.com/kv/get-started/) for this phone.
11. Give the namespace a unique name.
12. Copy the namespace ID.

The deployment command creates the Worker.
The configuration supplies the Durable Object and its first migration.

### Configure the project

1. Install [Node.js](https://nodejs.org/en/download) 24.5.0 or a later version of Node.js 24.
2. Run these commands.

```bash
cd gateway
npm ci
npx wrangler auth create healthbridge-selfhost --env-file /dev/null
```

3. In the browser, select the same Cloudflare account.
4. Review the permissions for Wrangler.
5. If you accept the permissions, authorize Wrangler.
6. In the same terminal, make the private configuration file.

```bash
cp -n target.example.properties target.properties
chmod 600 target.properties
```

7. Open `gateway/target.properties` in a text editor.
8. Replace the three values in the file.
9. Keep each field on a separate line.

| Field | Value |
| --- | --- |
| `origin` | `https://WORKER.SUBDOMAIN.workers.dev` with your Worker name and subdomain |
| `accountId` | The 32 hexadecimal characters of the account ID |
| `namespaceId` | The 32 hexadecimal characters of the KV namespace ID |

10. Remove any final slash from the address.
11. Do not add `/mcp` to the address.
12. Save the file.
13. In the same terminal, run `npm run configure`.
14. Compare the address in the result with your Worker name and subdomain.
15. If the address is incorrect, correct the file before you build the app.

The command uses the [Node.js proxy settings](https://nodejs.org/api/cli.html#--use-env-proxy) for the account check.
It checks account access and the [Workers subdomain](https://developers.cloudflare.com/api/workers/subdomains/methods/get/).
It uses the Wrangler profile named `healthbridge-selfhost`.
Only the Cloudflare API receives the OAuth credential for this check.
It also creates `gateway/HealthBridge.local.json` for clients that use OpenAPI.
The Android build reads the gateway address from `target.properties`.
The APK does not contain the account ID or the namespace ID.

## Build the app

1. Install a Java Development Kit (JDK) for Java 17.
2. Install [Android Studio](https://developer.android.com/studio).
3. Open **Tools → SDK Manager**.
4. Install **Android SDK Platform 37**.
5. On the **SDK Tools** tab, select **Show Package Details**.
6. Install **Android SDK Build-Tools 36.0.0**.
7. Install **Android SDK Platform-Tools**.
8. Record the **Android SDK Location**.
9. Download [Samsung Health Data SDK 1.1.0](https://developer.samsung.com/health/data/overview.html) from Samsung.
10. Review the Samsung terms before you use the library.
11. Extract the ZIP file.
12. Create the `app/libs` directory.
13. Copy `1.1.0/libs/samsung-health-data-api-1.1.0.aar` into `app/libs/`.
14. Keep only this AAR file in that directory.
15. Keep the Samsung notices with your local SDK.
16. In the terminal, enter the commands below.
17. At each prompt, enter the full directory path without quotation marks.

```bash
read -r -p "JDK 17 directory: " JAVA_HOME
read -r -p "Android SDK directory: " ANDROID_HOME
export JAVA_HOME ANDROID_HOME
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
java -version
adb devices
```

18. Check that Java reports version 17.
19. Check that only the intended phone has the status `device`.
20. Build the debug APK.
21. Run the tests and Android lint.

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest lintDebug
```

22. Check for `BUILD SUCCESSFUL`.
23. Install the app on the phone.

```bash
./gradlew installDebug
```

The project uses Gradle 9.4.1 and targets Android API 35.
The build puts the APK in `app/build/outputs/apk/debug/app-debug.apk`.
Without `gateway/target.properties`, the app permits only local access.

## Give the app access

1. Open **HealthBridge** on the phone.
2. Select **Grant Samsung Health Read Permissions**.
3. Select only the required data types.
4. For meals, select **Grant Health Connect Nutrition Permissions**.
5. To read and record meals, permit both operations.
6. For heart rate variability, resting heart rate, or respiratory rate, select **Review vital sign permissions**.
7. Select **Check last 28 days** to check for records.
8. For access when the app is closed, select **Allow background health reads** if available.
9. Leave **Allow unencrypted Wi-Fi** off.
10. Switch **MCP server** on.
11. Permit the notification for the service.
12. Check that the server shows **Running**.

The phone can supply only the measurements that a source app records.
An access permission does not create records.
The optional **Clinical measurements** permission gives authorized clients access to those measurements.

For remote access, go to [Pair the phone](#pair-the-phone).

## Connect a local client

**WARNING**

Keep the local token private.
A client with the token can read records and write meals.
Do not forward port 8080 through a router.

1. For a client on the computer, run `adb forward tcp:8080 tcp:8080`.
2. On the phone, open **Local access**.
3. Copy the **Bearer token**.
4. In the local MCP client, select **Streamable HTTP**.
5. Enter `http://127.0.0.1:8080/mcp` as the server address.
6. In the secure bearer field, paste the token.
7. If the client requires a header, use `Authorization` with the value `Bearer <token>`.
8. Replace `<token>` with the token.
9. Use only one method for authentication.
10. Ask the client to list the tools without a tool call.
11. After the USB test, run `adb forward --remove tcp:8080`.

A client on the phone uses the same address without USB.
For Wi-Fi, the app shows the network address after you enable **Allow unencrypted Wi-Fi**.
HTTP exposes the token and results to the network.
Use a trusted private network only.

## Pair the phone

**WARNING**

Do not replace a Worker for another service.
Deployment replaces the code for that Worker.

1. In HealthBridge, open **Remote access → Connection details**.
2. Compare the address with the value of `origin`.
3. Check that the phone adds `/mcp` to this address.
4. Select **Pairing ID → Copy ID**.
5. Use a private transfer method to move the ID to the computer.
6. In the project directory, create `gateway/pairing.txt`.
7. Put only the 64 characters of the ID in the file.
8. Run the configuration checks.

```bash
cd gateway
chmod 600 pairing.txt
npm run deploy -- --check
npm run deploy -- --dry-run
```

9. Check the Worker name, account, and subdomain again.
10. In the same terminal, run `npm run deploy`.
11. Compare the HTTPS address in the result with `origin`.
12. If the addresses differ, stop before you enable the tunnel.
13. In a browser, open the Worker address with `/health` at the end.
14. Check that the result contains `HealthBridge`.
15. On the phone, switch **Encrypted tunnel** on.
16. Wait for **Connected**.
17. In **Connection details**, select **Copy URL**.

The `/health` address checks only the Worker.
The **Connected** status confirms a tool list request through the gateway.
The pairing ID cannot authorize an AI client.

## Connect a remote client

**WARNING**

Do not put keys or codes in prompts, URLs, screenshots, or Git files.
Use only the credential fields for the specified client.

1. On the phone, open **Remote access → Manage agents**.
2. Select the client.
3. For a client without a name in the list, select **Other**.
4. Select **Create read-only key**.
5. Use a separate entry for each client.
6. Select the procedure for your client.

### ChatGPT

1. Open [ChatGPT Plugins](https://chatgpt.com/plugins) in a private workspace.
2. Select **+ → Add custom MCP server**.
3. Enter `HealthBridge` as the name if the form requests a name.
4. Enter the MCP address from **Copy URL**.
5. Select **OAuth**.
6. If the form requests a scope, enter `health:read`.
7. Review the access notice.
8. If you accept the terms, start the connection or select **Scan Tools**.
9. Complete the [OAuth procedure](#authorize-a-client-with-oauth).
10. Keep the plugin private.

The account and workspace determine which controls are available.
See [OpenAI's connection procedure](https://developers.openai.com/plugins/deploy/connect-chatgpt).

### Claude

1. Open **Settings → Connectors** in Claude.
2. Select **Add custom connector**.
3. Enter the MCP address.
4. Select **Continue**.
5. Check the name of the connector.
6. Select **OAuth** and **Automatic registration (DCR)**.
7. Select **Add**.
8. If necessary, select **Connect**.
9. Complete the [OAuth procedure](#authorize-a-client-with-oauth).

See the [Claude connector instructions](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp).

### Other MCP clients

1. Select a remote server with **Streamable HTTP**.
2. Paste the HTTPS address that ends in `/mcp`.
3. If the client supports OAuth with automatic registration, use the OAuth procedure.
4. For bearer authentication, select **Copy agent key** on the phone.
5. Paste the key into the secure bearer field only.
6. If the client requires a header, use `Authorization` with the value `Bearer <agent key>`.
7. Replace `<agent key>` with the key.
8. If the client has no secure field, stop.

### Authorize a client with OAuth

1. Check that the browser shows your Worker address.
2. Check the return address for the client.
3. Check the requested access.
4. If a value is incorrect, close the page.
5. On the phone, select the same agent in **Manage agents**.
6. Select **Copy OAuth code**.
7. Within five minutes, paste the code into **One-time code** on your Worker page.
8. Select **Allow this connection**.
9. Wait for the client to complete the tool scan.

Each code works once.
A new code cancels the previous code.

### Check the connection

1. Ask the client to list the HealthBridge tools without a tool call.
2. For a remote read-only connection, check for 64 tools.
3. To test a card without a health record, send the sample request below.

> Use only `get_meal_preview` for one test lunch.
> Use 480 kcal, 20 g protein, 64 g carbohydrates, 16 g fat, 8 g fiber, and 420 mg sodium.
> Do not save the meal.

4. Check for `saved: false` in the result.
5. In a client with MCP Apps support, check the meal card.
6. If you want to share your records, request `get_daily_summary` for today.

### Permit changes

**WARNING**

Give write access only to a trusted agent.
The agent can save a meal without a second request for approval.

1. In **Manage agents**, select the agent.
2. Switch **Allow meals and log requests** on.
3. For OAuth, reconnect the client with `health:read` and `meals:write`.
4. Check the requested access on the Worker page.
5. Complete the OAuth procedure with a new code.
6. Refresh the tool list.
7. Check for 64 read tools and 7 actions.
8. For a deletion or a wellness entry, open HealthBridge on the phone.
9. Review the request within 32 seconds.
10. Reject any unexpected request.

The seven actions are `log_nutrition`, `delete_nutrition_log`, `log_caffeine_event`, `log_daily_check_in`, `log_workout_rpe`, `save_beverage_profile`, and `log_caffeine_free_day`.
The phone controls **Share profile and GPS** and **Samsung food history** separately for each agent.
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

1. Configure a dedicated read-only agent.
2. Import `gateway/HealthBridge.local.json` from the configuration procedure.
3. Check the server address in the client.
4. Enter the agent key in the secure bearer field.
5. Select one of the five GET paths.

The paths are `/v1/summary`, `/v1/sleep`, `/v1/workouts`, `/v1/body`, and `/v1/vitals`.
The [public schema](HealthBridge-read-only.openapi.json) contains an inactive example address.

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
| Android reports an incompatible signature | Use the original key for the build. |
| Samsung Health denies access | Check developer mode and the permissions for your build. |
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

**CAUTION**

Keep the original Android signing key and app data.
If you remove the app, you lose local keys, pairing data, and stored reports.

1. For an update, record the current Git revision and Worker version.
2. Run `git pull --ff-only` from the project directory.
3. Repeat the build and test procedures with the same private configuration.
4. Install the update with the same signing key.
5. For remote access, repeat the deployment checks and deployment.
6. Start the server again.
7. Refresh the tools in each client.
8. Repeat the sample preview test.

For a failed gateway update, switch **Encrypted tunnel** off.
In Cloudflare, open the Worker deployment history.
Restore the last compatible version before you reconnect the phone.

| Purpose | Action |
| --- | --- |
| Stop remote access | Switch **Encrypted tunnel** off. |
| Stop both connections | Switch **MCP server** off. |
| Remove one agent | Select **Manage agents → Revoke** for the agent. Disconnect the client. |
| Replace the local token | Select **Local access → Regenerate**. Update each local client. |
| Remove health permissions | Remove HealthBridge access in Samsung Health and Health Connect. |
| Remove USB access | Disconnect the cable. Disable USB debugging. |

To retire the gateway, revoke all agents first.
Remove the dedicated Worker from your Cloudflare account.
Remove the dedicated KV namespace only if no other service needs it.
These steps cannot remove data that a client already received.

## Protect private information

Keep `gateway/target.properties`, `gateway/pairing.txt`, keys, and personal schemas outside Git.
Before each commit, examine `git diff --cached`.
Use synthetic examples in tests and issue reports.
Do not attach health records, logs, personal screenshots, or SDK files.

## License

The [MIT license](LICENSE) applies to the original HealthBridge code.
The Gradle wrapper has a [separate license](licenses/Gradle-LICENSE.txt) and [notices](licenses/Gradle-NOTICE.txt).
Each dependency keeps its own license.
Samsung supplies its SDK under separate terms.
