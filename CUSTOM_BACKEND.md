# Using an existing backend

If your API cannot return the [standard JSON](UPDATE_API_SPEC.md), convert its response with an
`UpdateResponseParser`. Everything after parsing (version rules, URL checks, download, verification) is
identical.

Suppose the server returns:

```json
{ "release": { "build": 42, "label": "4.2", "file": "https://cdn.example.com/app-42.apk", "force": 1 } }
```

```java
public final class MyCustomUpdateParser implements UpdateResponseParser {
    @Override
    public UpdateInfo parse(String responseBody) throws UpdateParseException {
        try {
            JSONObject release = new JSONObject(responseBody).getJSONObject("release");
            return new UpdateInfo.Builder()
                    .setVersionCode(release.getLong("build"))
                    .setVersionName(release.getString("label"))
                    .setDownloadUrl(release.getString("file"))
                    .setMandatory(release.optInt("force") == 1)
                    .build();
        } catch (JSONException e) {
            throw new UpdateParseException("Unexpected response", e);
        }
    }
}
```

```java
new SelfUpdateConfig.Builder()
        .setUpdateUrl("https://example.com/my-existing-api")
        .setResponseParser(new MyCustomUpdateParser())
        .build();
```

## Rules

- `versionCode`, `versionName` and `downloadUrl` are required. `build()` throws
  `IllegalArgumentException` for missing or malformed values.
- `versionCode` must be the APK's real version code. If your API only has a version name, add the code on the
  server; deriving it from a name is fragile, and a wrong value fails verification.
- Supply `sha256` whenever you can. Without it, only the APK's signature protects against corruption.
- Supply `appId` if the response contains one, so that a mix-up is detected before downloading.
- The parser runs on a background thread and only sees successful responses. Any exception it throws is
  reported as `INVALID_RESPONSE`; pass another code to `UpdateParseException` to be more specific.
- If the server says "no update" in its own way, return the installed version's data, which results in
  "up to date".

Requests are always `GET`. For another method or a signed request, put a small adapter in front of your API.
