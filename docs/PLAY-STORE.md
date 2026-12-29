# Google Play checklist

## Builds

| Build | File | Permissions | Update check |
|---|---|---|---|
| `github` | APK | `INTERNET` | yes |
| `play` | AAB (and a test APK) | none | no (Play does not allow self-updating) |

Files ending in `-TEST-KEY` are signed with a throwaway key and cannot be uploaded to Play.

(Android libraries add one app-private permission, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which grants
nothing.) Exported components: the launcher activity, and AndroidX's profile installer receiver, which only
the system can call.

## Signing

Create the key once, on your own computer, keep two private copies, and never replace it. Put it in the
repository secrets `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` (key alias `textstudio`).

    keytool -genkeypair -keystore release.p12 -storetype PKCS12 -alias textstudio -keyalg RSA -keysize 4096 -validity 10000
    base64 -w0 release.p12

With Play App Signing, Google signs what users install. If you want Play and GitHub installs to update each
other, give Play this same key when you set up app signing; otherwise they cannot replace one another.

## Still needed in Play Console

- Developer account with identity verification. New personal accounts need a closed test with at least 12
  testers for 14 days before production.
- Privacy policy at a public URL (see PRIVACY.md), and the Data safety form.
- Store listing: 512×512 icon, 1024×500 feature graphic, phone screenshots, descriptions.
- Content rating, target audience, ads declaration ("no ads").
- A unique app name check, and testing on real phones.
