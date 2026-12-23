# Release checklist

## First release only

- [ ] Check that `GROUP` in `gradle.properties` is exactly the namespace shown in the Central Portal
- [ ] Set the developer name in `gradle.properties` (`POM_DEVELOPER_NAME`)
- [ ] Complete the setup in [MAVEN_CENTRAL_PUBLISHING.md](../MAVEN_CENTRAL_PUBLISHING.md)
- [ ] Enable private vulnerability reporting in the GitHub repository settings
- [ ] Remove the "Not published yet" note from `README.md` once the artifacts can be downloaded

## Every release

- [ ] CI is green on `main`, including the device tests
- [ ] The public API was reviewed; breaking changes only in a major version
- [ ] `CHANGELOG.md` has a section for this version with today's date
- [ ] The version in the `README.md` installation snippet is right
- [ ] The full flow was tried on a device with the sample app, as described in
      [FASTAPI_BACKEND.md](../FASTAPI_BACKEND.md#try-it-with-the-sample-apps): permission, decline, retry, install,
      `COMPLETED` after restarting
- [ ] An update signed with another key is rejected with `SIGNATURE_MISMATCH`

## Release and verify

- [ ] Tag and push `vX.Y.Z`, then approve the `maven-central` environment
- [ ] The artifacts are on <https://repo1.maven.org/maven2/> (this can take a while)
- [ ] `./gradlew -p consumer-test assembleRelease -PsdkGroup=… -PsdkVersion=X.Y.Z` works without `sdkRepository`
- [ ] The GitHub Release exists and contains the artifacts
- [ ] `VERSION_NAME` in `gradle.properties` is raised to the next `-SNAPSHOT`
