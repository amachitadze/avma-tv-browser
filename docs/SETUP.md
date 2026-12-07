# Setup guide

**English** · [ქართული](SETUP.ka.md)

## 1. Put the project on GitHub and build the APK

1. Create a **public** repository and upload the whole project folder (including the hidden `.github` folder). Do not upload any `.jks` or `.keystore` file.
2. Finish steps 2, 3 and 3b below (Firebase and signing secrets).
3. Publish a release: **Releases → Draft a new release**, create a new tag such as `v2.15`, press **Publish**. The workflow *Release* (3-5 minutes) builds and signs the APK and attaches it as `AvMa-TV-Browser.apk`.

## 2. Create the Firebase project (for sync)

1. Open the [Firebase console](https://console.firebase.google.com) and click **Add project** (Analytics can be off).
2. Open **Firestore Database** and click **Create database**. Choose production mode and a region near you.

   ![Firestore database](images/setup-firestore.png)

3. In the **Rules** tab of Firestore paste the rules below and press **Publish**:

   ```
   rules_version = '2';
   service cloud.firestore {
     match /databases/{db}/documents {
       match /tvbrowser/{id} {
         allow get, create, update: if true;
         allow list, delete: if false;
       }
     }
   }
   ```
   A document can only be read when you know its exact ID, and nobody can list all IDs.
4. **Project settings → General → Your apps → Web (`</>`)**. Register an app (any name). Copy the `apiKey` and the `projectId`.
5. In the Google Cloud Console open **APIs & Services → Credentials**, select this key and under *API restrictions* allow only **Cloud Firestore API**.

## 3. Give the keys to the build

In your GitHub repository open **Settings → Secrets and variables → Actions** and add two *repository secrets*:

| Name | Value |
|---|---|
| `FIREBASE_API_KEY` | the `apiKey` from step 2 |
| `FIREBASE_PROJECT_ID` | the `projectId` from step 2 |

![GitHub secrets](images/setup-secrets.png)

The workflow passes them to the build, so the **next** build contains them. Adding a secret does not change an APK that was already built. Push any change (or run the workflow manually) and install the new APK.

> The key is stored inside the APK and can be extracted from it. That is normal for Firebase. Real protection comes from the Firestore rules and the API restriction above.

> **Error "The database (default) does not exist"?** The app tries both `(default)` and a database named `default`. If it still fails, check that a Firestore database exists in this exact project and that the project ID secret is correct.

## 3b. Signing key for releases

Releases are signed with your own private key. The key is **never** stored in the repository; the old `app/tvb.keystore` file must be deleted from it. Create the key once on your computer (Java is needed):

```
keytool -genkeypair -keystore tvb-release.jks -storetype PKCS12 -alias tvb -keyalg RSA -keysize 2048 -validity 10000
```

Then add four more repository secrets:

| Name | Value |
|---|---|
| `TVB_KEYSTORE_BASE64` | the .jks file as base64 (PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("tvb-release.jks"))`) |
| `TVB_STORE_PASSWORD` | the keystore password |
| `TVB_KEY_ALIAS` | `tvb` |
| `TVB_KEY_PASSWORD` | the key password |

Keep the .jks file and the passwords safe. If they are lost, users have to uninstall the app once to get later updates. The app installs an update only when it is signed with the same key as the installed app, so nobody else can push a fake update.

## 4. Install on the TV

1. **Developer options:**
   - *Google TV / Chromecast:* Settings → System → About → tap **Android TV OS build** 7 times.
   - *Fire TV:* Settings → My Fire TV → About → click the device name 7 times. Then open **Developer options** and enable *Install unknown apps* for **Downloader**.
2. Install **Downloader** and open the APK link:  
   `github.com/YOUR-USER/YOUR-REPO/releases/latest/download/AvMa-TV-Browser.apk`
3. Later updates: **Settings → Update** inside the app. The first time, Android asks you to allow installing unknown apps for AvMa TV Browser.

> If you installed an older build that was signed with a different key (the previous `tvb.keystore`), uninstall it once before installing the new one.

## 5. Test on a tablet or phone

Download the APK in the device's browser and open it. To check the remote-control logic, connect a Bluetooth keyboard (arrow keys and Enter replace the D-pad).
