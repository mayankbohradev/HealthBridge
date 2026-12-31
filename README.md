# HealthBridge

**Ask ChatGPT or Claude about your Samsung Health data.**

> How much did I sleep this week? Show each night and compare it with last week.

HealthBridge reads sleep, activity, and workouts from Samsung Health. It uses Health Connect for your meal diary.
You choose what to share. Start with read-only access.

**Version 4.5.3** · Android 10 or later · 71 MCP tools (64 read tools and 7 optional actions)

[First installation](#before-you-start) · [Connect an account](#connect-your-ai-account) · [Test the connection](#check-the-connection) · [Get help](#correct-a-problem)

![HealthBridge on Android beside a weekly sleep chart and a daily summary. All values are examples.](docs/images/overview.png)

<details>
<summary>See two more examples with sample data</summary>

**How did my heart rate change this week?**

![A chart with seven daily averages and the heart rate range for one day.](docs/images/heart-rate.png)

**How much fiber and sodium did I log today?**

![A meal diary with two meals, 13 g of fiber, and 435 mg of sodium.](docs/images/meal-diary.png)

</details>

## Start here

**Can I install HealthBridge from my phone?** This release has no ready-to-install Android file (APK).
You need a computer for the first installation and for updates.

| What do you see? | Next step |
| --- | --- |
| I do not have HealthBridge yet. | [Check what you need](#before-you-start). |
| HealthBridge is on my phone. | [Choose what to share](#give-the-app-access). |
| The encrypted tunnel says **Connected**. | [Connect ChatGPT or Claude](#connect-your-ai-account). |
| I already connected my account. | [Test the connection](#check-the-connection). |

[Preview all 71 cards](docs/guide.md#preview-the-cards) with sample data. You do not need a phone or account for the preview.

## Before you start

First, check that your **personal** account lets you add HealthBridge. Choose one assistant.

- **ChatGPT** — Open [Plugins](https://chatgpt.com/plugins) in a browser. Look for **+ → Add custom MCP server**.
- **Claude** — Open [Claude](https://claude.ai/) in a browser. Look for **Settings → Connectors → + Add → Add custom connector**.

The Model Context Protocol (MCP) lets your assistant request data from HealthBridge.
If the option is missing, check [ChatGPT access](https://developers.openai.com/plugins/deploy/connect-chatgpt) or [Claude access](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp) before you continue.

For either assistant, you need a USB data cable and your own [Cloudflare account](https://dash.cloudflare.com/).
Cloudflare runs a small service called a **Worker**. It passes requests between your assistant and your phone.
After setup, **you can turn off your computer**. Keep the Android phone online.

> [!IMPORTANT]
> Cloudflare processes the requests and results. Your AI provider can keep the information it receives.
> Use a private account. Check [Cloudflare prices](https://developers.cloudflare.com/workers/platform/pricing/) before you continue.

For a phone or USB connection without Cloudflare, follow the [local instructions](docs/guide.md#connect-a-local-client).

## Prepare the phone

1. On Android 10 or later, install [Samsung Health](https://play.google.com/store/apps/details?id=com.sec.android.app.shealth) version 6.30.2 or later.
2. Open Samsung Health. Sign in to your Samsung account.
3. If you use a watch or ring, sync it with the phone.
4. Check that Samsung Health shows a record you recognize, such as yesterday’s steps.

<details>
<summary>Optional — I want meals or extra heart and breathing measurements</summary>

1. On Android 14 or later, search for **Health Connect** in **Settings**.
2. On Android 10 through 13, install [Health Connect](https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata).
3. In Health Connect, open **App permissions → Samsung Health**.
4. Select the measurements that Samsung Health can write to Health Connect.
5. To import meals into Samsung Health, allow it to read **Nutrition** if available.

Samsung Health controls the import. You can check your meal in Health Connect even if Samsung Health does not show it.

</details>

## Install HealthBridge

These steps are for a personal development test. Samsung requires [app registration](https://developer.samsung.com/health/data/guide/app-verification.html) before public distribution.
If you need help, ask someone you trust to guide you. Keep your accounts and codes private.

Open each step below to see the instructions. For ChatGPT or Claude, complete step 2 **before** you install the app.
For local use only, skip steps 2 and 4.

### Get the source

<details>
<summary><strong>Step 1 · Download the files and open the project in Android Studio</strong></summary>

Download these items on your computer. You do not need to write code.

| Item | What to do |
| --- | --- |
| [HealthBridge source ZIP](https://github.com/mayankbohradev/HealthBridge/archive/refs/heads/main.zip) | Extract the ZIP. Open the folder that contains `app`, `gateway`, and `gradlew`. This is the project folder. |
| [Samsung Health Data SDK](https://developer.samsung.com/health/data/overview.html) | Find **SDK download**. Review the terms for **1.1.0**. Download and extract the ZIP. |
| [Android Studio](https://developer.android.com/studio) | Install Android Studio. Complete its setup wizard. |
| [Node.js 24](https://nodejs.org/en/download) | For Cloudflare only, install version 24.5.0 or a newer 24.x release. |

1. In the project folder, open `app`. Create a folder named `libs` inside it.
2. In the Samsung download, find `1.1.0/libs/samsung-health-data-api-1.1.0.aar`.
3. Copy only that file into the new `libs` folder.
4. Check the result against this example.

```text
HealthBridge-main/
├── app/
│   └── libs/
│       └── samsung-health-data-api-1.1.0.aar
├── gateway/
└── gradlew
```

5. In Android Studio, open **More Actions → SDK Manager** or **Tools → SDK Manager**.
6. Under **SDK Platforms**, select **Android SDK Platform 37**.
7. Under **SDK Tools**, select **Show Package Details**.
8. Select **Android SDK Build-Tools 36.0.0** and **Android SDK Platform-Tools**.
9. Select **Apply**. Wait for the installation to finish.
10. Select **Open** in Android Studio. Choose the project folder.

</details>

### Prepare the gateway

<details>
<summary><strong>Step 2 · Give the app your Cloudflare address</strong></summary>

**Collect three values in Cloudflare**

1. Open the [Cloudflare dashboard](https://dash.cloudflare.com/). Select your personal account.
2. Open **Workers & Pages**. Copy your [Account ID](https://developers.cloudflare.com/fundamentals/account/find-account-and-zone-ids/).
3. Find your [workers.dev subdomain](https://developers.cloudflare.com/workers/configuration/routing/workers-dev/). If Cloudflare asks, register one.
4. Choose an unused Worker name, such as `healthbridge`. Use lowercase letters, digits, or internal hyphens. HealthBridge creates the Worker when you pair the phone.
5. Open **Workers KV**. Create a [namespace](https://developers.cloudflare.com/kv/get-started/) named `healthbridge-phone` for this phone. It stores access permissions and tokens.
6. Copy its **Namespace ID**. This value differs from your Account ID.

**Enter the values on your computer**

1. In Android Studio, select **Project** in the file panel. Open the `gateway` folder.
2. Select `target.example.properties`. Copy and paste it into the same folder. Name the copy `target.properties`.
3. In the copy, replace the text after each `=` sign.

| Line | What to enter |
| --- | --- |
| `origin` | Use `https://WORKER.SUBDOMAIN.workers.dev`. Replace `WORKER` with your Worker name and `SUBDOMAIN` with the part before `.workers.dev`. |
| `accountId` | Paste the 32 characters of your Account ID. |
| `namespaceId` | Paste the 32 characters of your Namespace ID. |

4. Save the file. The address must end in `.dev` with no slash or `/mcp`.
5. In Android Studio, open **View → Tool Windows → Terminal**.
6. Start in the project folder. Paste one line at a time. Press **Enter** after each line.

```sh
cd gateway
npm ci
npx wrangler auth create healthbridge-selfhost
```

7. In the browser, check the Cloudflare account. Review the permissions for Wrangler, the Cloudflare setup tool.
8. If you agree, authorize Wrangler.
9. In the same terminal, run `npm run configure`.

**Check** — Look for `Account check complete` and your Worker address.
Keep this terminal open in `gateway` for the pairing step.

</details>

### Build the app

<details>
<summary><strong>Step 3 · Install your copy on the Android phone</strong></summary>

1. In Android Studio, select **File → Sync Project with Gradle Files**. Wait for the sync to finish.
2. On a Galaxy phone, open **Settings → About phone → Software information**. Tap **Build number** seven times unless developer options are already on.
3. Open **Settings → Developer options**. Enable [USB debugging](https://developer.android.com/studio/debug/dev-options).
4. Connect the unlocked phone to the computer with the USB cable.
5. Approve USB access only for your own computer.
6. In Android Studio, select **app** and your phone in the top toolbar.
7. Select the green **Run ▶** button. [Android Studio installs the app](https://developer.android.com/studio/run/device).

**Check** — HealthBridge opens on the phone. USB debugging only lets you install the app.
Before you request Samsung records, [check Samsung’s separate development test requirements](docs/guide.md#test-samsung-health-access).

</details>

## Give the app access

1. In HealthBridge, find **Health access**.
2. Tap **Grant Samsung Health Read Permissions**.
3. Select only the data you want to share, such as steps or sleep.
4. Under **Local access**, leave **Allow unencrypted Wi-Fi** off.
5. Turn on **MCP server**. Allow the service notification.

**Check** — The server shows **Running**. This means the phone is ready for requests.

<details>
<summary>Optional — Add meals, extra measurements, or access while the app is closed</summary>

- For meals, tap **Grant Health Connect Nutrition Permissions**. Allow nutrition reads. To save meals, also allow writes.
- For heart rate variability, resting heart rate, or respiratory rate, tap **Review vital sign permissions**.
- To check which measurements exist, tap **Check last 28 days**.
- For Health Connect access in the background, tap **Allow background health reads** if available.

</details>

For local use, [connect your local client](docs/guide.md#connect-a-local-client) and stop here.

## Pair the phone

This links your phone to your Cloudflare account. Skip this step if the tunnel already shows **Connected**.

<details>
<summary><strong>Step 4 · Pair the phone and check for Connected</strong></summary>

1. **On the phone**, open **Remote access → Connection details**.
2. Check that the address matches your Worker address with `/mcp` at the end.
3. Tap **Pairing ID → Copy ID**.
4. **On the computer**, right-click `gateway` in Android Studio. Select **New → File**. Name the file `pairing.txt`.
5. Transfer the ID privately. Save only its 64 characters in the file.
6. Return to the terminal in `gateway`. If a new terminal starts in the project folder, run `cd gateway`.
7. Run both checks.

```sh
npm run deploy -- --check
npm run deploy -- --dry-run
```

> [!WARNING]
> Check the account and Worker name before you continue. The next command replaces any Worker with that name.

8. If both checks pass and the name is unused, run `npm run deploy`.
9. In a browser, replace `/mcp` at the end of the phone’s address with `/health`. Look for `HealthBridge`.
10. **On the phone**, turn on **Encrypted tunnel**.

**Check** — Wait for **Connected**. You can now disconnect the USB cable and disable USB debugging.

</details>

## Connect your AI account

Check that **Encrypted tunnel** shows **Connected**. Keep the phone nearby.
If possible, use your phone’s browser for sign-in. You can then paste the code on the same device.

| What you need | Where to use it |
| --- | --- |
| **Copy URL** | Paste this address into ChatGPT or Claude. It ends in `/mcp`. |
| **Copy OAuth code** | Paste this one-time code only on your HealthBridge sign-in page. |
| **Pairing ID** | Use this only for the Cloudflare step. It cannot connect your AI account. |

1. On the phone, open **Remote access → Connection details**. Tap **Copy URL**.
2. Open **Remote access → Manage agents**. Select **ChatGPT** or **Claude**.
3. Tap **Create read-only key**. Leave **Allow meals and log requests** off.
4. Choose [ChatGPT](#chatgpt) or [Claude](#claude) below. To use both, repeat these steps for the other assistant.

### ChatGPT

1. In your personal workspace, open [ChatGPT Plugins](https://chatgpt.com/plugins).
2. Select **+ → Add custom MCP server**.
3. Enter `HealthBridge` for the name and `Read my Android health records` for the description.
4. Under **Connection**, choose the server URL option. Paste the HTTPS address from **Copy URL**.
5. Select **OAuth**. If ChatGPT asks for a scope, enter `health:read`.
6. Review the notice. If you agree, tick the confirmation box. Select **Create as a plugin**.
7. [Approve the connection](#approve-the-connection) when the sign-in page opens.
8. Install the private plugin. In a new chat, type `@` and select **HealthBridge**.

[OpenAI instructions](https://developers.openai.com/plugins/deploy/connect-chatgpt) · [Test ChatGPT](#check-the-connection)

### Claude

1. Open **Settings → Connectors → + Add → Add custom connector** in [Claude](https://claude.ai/).
2. Paste the URL from **Copy URL**. Select **Continue**.
3. Check the name **HealthBridge**. Choose **OAuth → Automatic registration (DCR)**.
4. Select **Add**. If Claude shows **Connect**, select it.
5. [Approve the connection](#approve-the-connection). Enable HealthBridge in a new chat.

[Claude instructions](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp) · [Other assistants](docs/guide.md#other-mcp-clients)

### Approve the connection

> [!WARNING]
> Never paste an access code or key into a chat. Enter the code only on your own Worker page.

1. In the browser, check your Worker address, the return address, and the requested permissions.
2. If you do not recognize them, close the page.
3. On your phone, open **Manage agents**. Select the same assistant.
4. Tap **Copy OAuth code**. Use the code once within five minutes.
5. On the **Connect this app?** page, paste the code into **One-time code**.
6. Select **Allow this connection**. Return to your assistant to finish the connection.

## Check the connection

Try this request first. It uses sample data and does not save a meal.

> Use only HealthBridge’s `get_meal_preview` tool. Preview one test lunch called “Rice bowl”.
> Use 480 kcal, 20 g protein, 64 g carbohydrates, 16 g fat, 8 g fiber, and 420 mg sodium.
> Show the saved status. Do not save anything.

**Check** — Look for a HealthBridge tool call, 480 kcal, and `saved: false`.
Some assistants show text instead of a card. A response without a tool call does not confirm the connection.

When you are ready to share a record, ask **“Use HealthBridge to show yesterday’s steps.”**
Compare the result with the same date in Samsung Health.

## What can I ask next?

| Try this question | What you need |
| --- | --- |
| How did my sleep change over the last seven nights? | Sleep access and synced records |
| Which workouts did I record last week? | Exercise access |
| How much fiber and sodium did I log today? | [Health Connect meals](#give-the-app-access) |
| What are my three caffeine cutoff estimates today? | [Caffeine and sleep history](docs/guide.md#compare-the-three-caffeine-cutoffs) |
| What time do you expect me to fall asleep tonight? | [Daily bedtime forecasts](docs/guide.md#set-up-daily-bedtime-forecasts) |

For details about all these features, see the [feature guide](docs/guide.md#use-the-data).
HealthBridge provides wellness estimates. Do not use them for diagnosis or treatment.

### Permit changes

<details>
<summary><strong>Optional · Let your assistant save meals and request other changes</strong></summary>

> [!WARNING]
> Only give this access to an assistant you trust. It can save meals without further approval.

1. Give HealthBridge permission to read and write nutrition in Health Connect.
2. In **Manage agents**, select your assistant. Turn on **Allow meals and log requests**.
3. Reconnect the existing assistant with `health:read` and `meals:write`. Use a new [one-time code](#approve-the-connection).
4. Refresh the tools. The full list has **64 read tools and 7 actions**.

For a deletion or wellness entry, review the request on your phone within 32 seconds.
If a meal request times out, [check your diary before you retry](docs/guide.md#prevent-duplicate-meals).

</details>

## Correct a problem

| What you see | What to check |
| --- | --- |
| The terminal cannot find `npm` | Install Node.js 24. Restart Android Studio. Open a new terminal. |
| My phone is missing from Android Studio | Unlock it. Check the cable and the USB approval prompt. [Check USB access](https://developer.android.com/studio/run/device). |
| Android Studio cannot find the Samsung file | Compare the name and folder with [the example](#get-the-source). |
| Samsung Health denies access | Check [Samsung’s requirements for your build](docs/guide.md#test-samsung-health-access). |
| **Local access only** | [Prepare the gateway](#prepare-the-gateway). Sync and build the app again. |
| **Running** without **Connected** | Check the phone’s internet connection. Compare the Worker address and [pairing ID](#pair-the-phone). |
| **Copy OAuth code** is gray | Start **MCP server**. Wait for **Encrypted tunnel** to show **Connected**. |
| The code expired | Tap **Copy OAuth code** again. Use only the newest code. |
| The assistant cannot find HealthBridge | Check the account, the `/mcp` address, and the connection. Refresh the tools. Start a new chat. |
| A result is empty | Check the date in the source app. Sync the device. Review **Health access**. |
| The server stopped after a restart | Unlock the phone once. Open HealthBridge and turn on **MCP server**. |

[More fixes and error codes](docs/guide.md#correct-a-problem)

## Update or remove access

- **Pause remote access** — Turn off **Encrypted tunnel**. To stop local access and forecasts too, turn off **MCP server**.
- **Remove one assistant** — In **Manage agents**, select the assistant. Tap **Revoke**. Confirm the request. Disconnect it in the AI account.
- **Update the app** — Keep the original installation and signing key. [Follow the update steps](docs/guide.md#update-or-remove-access).

Removing the app deletes local keys, pairing data, and reports. It cannot erase information an assistant already received.

[Privacy and data flow](docs/guide.md#protect-private-information) · [Build and test commands](docs/guide.md#build-from-a-terminal) · [Feature guide](docs/guide.md)

## License

The [MIT license](LICENSE) applies to the original HealthBridge code.
The Gradle wrapper has a [separate license](licenses/Gradle-LICENSE.txt) and [notices](licenses/Gradle-NOTICE.txt).
Each dependency keeps its own license.
Samsung supplies its SDK under separate terms.
