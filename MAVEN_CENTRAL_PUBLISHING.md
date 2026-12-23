# Publishing to Maven Central

Releases are built and published by [`release.yml`](.github/workflows/release.yml) when a version tag is
pushed. A published version can never be changed or deleted.

## One-time setup

### 1. Namespace

1. Sign in to the [Central Portal](https://central.sonatype.com) **with the GitHub account that owns the
   repository**. The namespace `io.github.<username>` is then verified automatically; check it under
   *Namespaces*. A custom domain needs a DNS TXT record instead.
2. Check that the namespace is exactly `io.github.abhi-sirohi`, including upper and lower case. If it differs,
   change it in [`gradle.properties`](gradle.properties),
   [`consumer-test/gradle.properties`](consumer-test/gradle.properties) and the documentation before the first
   release.

The Java packages (`io.selfupdate.*`) are independent of the Maven group and need no change.

### 2. Portal token

Generate a user token under *Account → Generate User Token*. It consists of a username and a password, which are
not your login credentials.

### 3. Signing key

```bash
gpg --full-generate-key
```

```bash
gpg --list-secret-keys --keyid-format short
```

```bash
gpg --keyserver keyserver.ubuntu.com --send-keys YOUR_KEY_ID
```

```bash
gpg --armor --export-secret-keys YOUR_KEY_ID
```

The last command prints the private key for the `SIGNING_KEY` secret. Store a backup and the passphrase in a
password manager, and do not write the key to a file in the repository. This key signs the artifacts; it is unrelated
to Android app signing.

### 4. GitHub

Under *Settings → Environments*, create `maven-central`, add yourself as a required reviewer, limit it to tags
matching `v*`, and add these secrets:

| Secret | Value |
|---|---|
| `MAVEN_CENTRAL_USERNAME` | Token username |
| `MAVEN_CENTRAL_PASSWORD` | Token password |
| `SIGNING_KEY` | Complete armored private key, including the header and footer lines |
| `SIGNING_KEY_ID` | Last 8 characters of the key ID |
| `SIGNING_KEY_PASSWORD` | Passphrase |

## First release

Upload it by hand once, so that you can inspect it before it becomes permanent. Put the credentials in
`~/.gradle/gradle.properties`, never in this repository, as `mavenCentralUsername`, `mavenCentralPassword`,
`signingInMemoryKey` (with line breaks written as `\n`), `signingInMemoryKeyId` and `signingInMemoryKeyPassword`.

```bash
./gradlew publishToMavenCentral -PVERSION_NAME=1.0.0
```

This uploads without releasing. In the portal, open *Deployments*, wait for validation, check the files, and
choose *Publish* or *Drop*. If you publish this way, do not also push the tag `v1.0.0`: the workflow would try to
publish the same version again and fail. Create the GitHub release by hand, or drop the deployment and let the
workflow do everything.

## Later releases

Follow the [release checklist](docs/RELEASE_CHECKLIST.md), then:

```bash
git tag -a v1.1.0 -m "v1.1.0"
```

```bash
git push origin v1.1.0
```

The workflow validates everything, waits for your approval, publishes, and creates the GitHub release. The tag
determines the version. Tags such as `v1.1.0-beta.1` become pre-releases.

A release is only complete when the artifacts can be downloaded from Maven Central, which may take a while after
publishing. Verify it with the consumer project:

```bash
./gradlew -p consumer-test assembleRelease -PsdkGroup=io.github.abhi-sirohi -PsdkVersion=1.1.0
```

## Check without publishing

```bash
./gradlew publishToMavenLocal -Dmaven.repo.local=/tmp/m2
```

Snapshots are not signed. A release version requires the signing properties.
