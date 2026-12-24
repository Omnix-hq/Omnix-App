use semver::Version;
use serde_json::Value;
use std::time::Duration;
use tauri::Url;

pub const ACTION_URL: &str = "https://www.omni-x.co.in/.well-known/omnix-update";
pub const HELP_URL: &str = "https://www.omni-x.co.in/.well-known/omnix-update/help";
const REPOSITORY_API: &str = "https://api.github.com/repositories/1482620717";
const RELEASE_CDN_PREFIX: &str = "/github-production-release-asset/1482620717/";
const REPOSITORIES: [&str; 2] = ["bibek200620/Omnix-App", "Omnix-hq/Omnix-App"];
const IOS_ASSET: &str = "omnix-ios-store.txt";

#[derive(Clone)]
pub struct AvailableUpdate {
    pub version: Version,
    #[cfg(desktop)]
    pub release_url: String,
    pub apple_url: Option<Url>,
    pub notes: String,
}

impl AvailableUpdate {
    pub fn apple_channel(&self) -> &str {
        match self.apple_url.as_ref().and_then(Url::host_str) {
            Some("testflight.apple.com") => "testflight",
            Some("apps.apple.com") => "app-store",
            _ => "",
        }
    }
}

pub fn asset_name() -> Option<&'static str> {
    match std::env::consts::OS {
        "ios" => Some(IOS_ASSET),
        "macos" if cfg!(target_arch = "aarch64") => Some("omnix-macos-arm64.dmg"),
        "macos" => Some("omnix-macos-x64.dmg"),
        "windows" if cfg!(target_arch = "x86_64") => Some("omnix-windows-x64-setup.exe"),
        _ => None,
    }
}

pub async fn check(asset: &str) -> Option<AvailableUpdate> {
    let client = reqwest::Client::builder()
        .user_agent(concat!("Omnix/", env!("CARGO_PKG_VERSION")))
        .timeout(Duration::from_secs(8))
        .https_only(true)
        .redirect(reqwest::redirect::Policy::none())
        .tls_backend_preconfigured(public_tls_config()?)
        .build()
        .ok()?;
    let response = client
        .get(format!("{REPOSITORY_API}/releases/latest"))
        .header(reqwest::header::ACCEPT, "application/vnd.github+json")
        .send()
        .await
        .ok()?;
    let release = serde_json::from_slice(&bounded_body(response, 1_048_576).await?).ok()?;
    let version = available_version(&release, &Version::parse(env!("CARGO_PKG_VERSION")).ok()?)?;
    let repository = release_repository(&release, &version)?;
    let marker = release_asset(&release, repository, &version, asset)?;
    let (apple_url, notes) = if asset == IOS_ASSET {
        let id = marker.get("id")?.as_u64()?;
        let size = usize::try_from(marker.get("size")?.as_u64()?).ok()?;
        if !(1..=4096).contains(&size) {
            return None;
        }
        let mut response = client
            .get(format!("{REPOSITORY_API}/releases/assets/{id}"))
            .header(reqwest::header::ACCEPT, "application/octet-stream")
            .send()
            .await
            .ok()?;
        if matches!(response.status().as_u16(), 301 | 302 | 303 | 307 | 308) {
            let redirect = release_cdn_url(
                response
                    .headers()
                    .get(reqwest::header::LOCATION)?
                    .to_str()
                    .ok()?,
            )?;
            response = client.get(redirect).send().await.ok()?;
        }
        let body = bounded_body(response, size).await?;
        if body.len() != size || !matches_digest(&body, marker.get("digest")?.as_str()?) {
            return None;
        }
        let apple_url = apple_update_url(std::str::from_utf8(&body).ok()?.trim())?;
        let notes = release["body"]
            .as_str()
            .unwrap_or_default()
            .trim()
            .chars()
            .take(5000)
            .collect();
        (Some(apple_url), notes)
    } else {
        (None, String::new())
    };
    Some(AvailableUpdate {
        version,
        #[cfg(desktop)]
        release_url: release.get("html_url")?.as_str()?.to_owned(),
        apple_url,
        notes,
    })
}

fn release_cdn_url(value: &str) -> Option<Url> {
    let raw = value.strip_prefix("https://release-assets.githubusercontent.com")?;
    let url = Url::parse(value).ok()?;
    if raw.split('?').next()? != url.path()
        || url.fragment().is_some()
        || url.host_str()? != "release-assets.githubusercontent.com"
    {
        return None;
    }
    let key = url.path().strip_prefix(RELEASE_CDN_PREFIX)?;
    if key.len() != 36
        || !key.bytes().enumerate().all(|(index, byte)| match index {
            8 | 13 | 18 | 23 => byte == b'-',
            _ => byte.is_ascii_hexdigit(),
        })
    {
        return None;
    }
    Some(url)
}

fn matches_digest(body: &[u8], expected: &str) -> bool {
    let digest = ring::digest::digest(&ring::digest::SHA256, body);
    let actual = digest
        .as_ref()
        .iter()
        .map(|byte| format!("{byte:02x}"))
        .collect::<String>();
    expected.strip_prefix("sha256:") == Some(actual.as_str())
}

async fn bounded_body(mut response: reqwest::Response, limit: usize) -> Option<Vec<u8>> {
    if response.status() != reqwest::StatusCode::OK {
        return None;
    }
    let mut body = Vec::new();
    while let Some(chunk) = response.chunk().await.ok()? {
        if chunk.len() > limit - body.len() {
            return None;
        }
        body.extend_from_slice(&chunk);
    }
    Some(body)
}

fn apple_update_url(value: &str) -> Option<Url> {
    let url = Url::parse(value).ok()?;
    if url.scheme() != "https"
        || url.port().is_some()
        || !url.username().is_empty()
        || url.password().is_some()
    {
        return None;
    }
    let mut path = url.path_segments()?;
    let valid = match url.host_str()? {
        "apps.apple.com" => {
            let id = path.next_back()?.strip_prefix("id")?;
            path.any(|segment| segment == "app")
                && !id.is_empty()
                && id.bytes().all(|byte| byte.is_ascii_digit())
        }
        "testflight.apple.com" => {
            path.next() == Some("join")
                && path.next().is_some_and(|code| {
                    !code.is_empty() && code.bytes().all(|byte| byte.is_ascii_alphanumeric())
                })
                && path.next().is_none()
        }
        _ => false,
    };
    valid.then_some(url)
}

pub(crate) fn public_tls_config() -> Option<rustls::ClientConfig> {
    // Bundled public roots let the native check run on Android without a Java verifier.
    let roots = rustls::RootCertStore::from_iter(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    #[allow(
        deprecated,
        reason = "Ring builds with the Android NDK and supports GitHub's TLS endpoints"
    )]
    let provider = rustls::crypto::ring::default_provider();
    Some(
        rustls::ClientConfig::builder_with_provider(provider.into())
            .with_safe_default_protocol_versions()
            .ok()?
            .with_root_certificates(roots)
            .with_no_client_auth(),
    )
}

fn available_version(release: &Value, installed: &Version) -> Option<Version> {
    if release.get("draft")?.as_bool()? || release.get("prerelease")?.as_bool()? {
        return None;
    }
    let tag = release.get("tag_name")?.as_str()?.strip_prefix('v')?;
    let latest = Version::parse(tag).ok()?;
    (latest.pre.is_empty() && latest.build.is_empty() && latest.cmp_precedence(installed).is_gt())
        .then_some(latest)
}

fn release_repository(release: &Value, version: &Version) -> Option<&'static str> {
    let id = release["id"].as_u64().filter(|id| *id > 0)?;
    REPOSITORIES.into_iter().find(|repository| {
        release["url"].as_str()
            == Some(&format!(
                "https://api.github.com/repos/{repository}/releases/{id}"
            ))
            && release["html_url"].as_str()
                == Some(&format!(
                    "https://github.com/{repository}/releases/tag/v{version}"
                ))
    })
}

fn release_asset<'a>(
    release: &'a Value,
    repository: &str,
    version: &Version,
    asset: &str,
) -> Option<&'a Value> {
    release.get("assets")?.as_array()?.iter().find(|item| {
        let Some(id) = item["id"].as_u64().filter(|id| *id > 0) else {
            return false;
        };
        item["name"].as_str() == Some(asset)
            && item["state"].as_str() == Some("uploaded")
            && item["url"].as_str()
                == Some(&format!(
                    "https://api.github.com/repos/{repository}/releases/assets/{id}"
                ))
            && item["browser_download_url"].as_str()
                == Some(&format!(
                    "https://github.com/{repository}/releases/download/v{version}/{asset}"
                ))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn notices_only_new_stable_releases() {
        let installed = Version::parse("0.1.4").unwrap();
        let mut release = serde_json::json!({
            "tag_name": "v0.1.10", "draft": false, "prerelease": false,
        });
        assert_eq!(
            available_version(&release, &installed).unwrap().to_string(),
            "0.1.10"
        );
        for tag in [
            "v0.1.4",
            "v0.1.3",
            "v0.2.0-beta.1",
            "v0.2.0+build",
            "vbroken",
        ] {
            release["tag_name"] = tag.into();
            assert!(available_version(&release, &installed).is_none(), "{tag}");
        }
        release["tag_name"] = "v0.2.0".into();
        release["draft"] = true.into();
        assert!(available_version(&release, &installed).is_none());
    }

    #[test]
    fn accepts_release_assets_from_both_trusted_owners() {
        let version = Version::parse("0.1.8").unwrap();
        let asset = "omnix-windows-x64-setup.exe";
        for repository in REPOSITORIES {
            let mut release = serde_json::json!({
                "id": 1234,
                "url": format!("https://api.github.com/repos/{repository}/releases/1234"),
                "html_url": format!("https://github.com/{repository}/releases/tag/v{version}"),
                "assets": [{
                    "id": 5678,
                    "name": asset,
                    "state": "uploaded",
                    "url": format!("https://api.github.com/repos/{repository}/releases/assets/5678"),
                    "browser_download_url": format!("https://github.com/{repository}/releases/download/v{version}/{asset}"),
                }],
            });
            assert_eq!(release_repository(&release, &version), Some(repository));
            assert!(release_asset(&release, repository, &version, asset).is_some());
            release["assets"][0]["browser_download_url"] = "https://example.org/setup.exe".into();
            assert!(release_asset(&release, repository, &version, asset).is_none());
            release["url"] = "https://api.github.com/repos/other/Omnix-App/releases/1234".into();
            assert!(release_repository(&release, &version).is_none());
        }
    }

    #[test]
    fn allows_one_release_cdn_destination_for_the_stable_identity() {
        let path =
            "/github-production-release-asset/1482620717/4ba49fca-e6ec-43ea-98cc-82ec5769719d";
        let host = "release-assets.githubusercontent.com";
        assert!(release_cdn_url(&format!("https://{host}{path}?sig=abc")).is_some());
        for url in [
            format!("http://{host}{path}"),
            format!("https://{host}:443{path}"),
            format!("https://{host}.example.com{path}"),
            format!("https://{host}@example.com{path}"),
            format!("https://{host}{path}#fragment"),
            format!("https://{host}/untrusted/..{path}"),
            format!("https://{host}{}", path.replace("1482620717", "1")),
        ] {
            assert!(release_cdn_url(&url).is_none(), "{url}");
        }
    }

    #[test]
    fn checks_the_ios_marker_digest_before_using_it() {
        let checksum = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        assert!(matches_digest(b"abc", checksum));
        assert!(!matches_digest(b"abd", checksum));
        assert!(!matches_digest(b"abc", ""));
    }

    #[test]
    fn ios_updates_open_an_apple_distribution_page() {
        for url in [
            "https://apps.apple.com/us/app/omnix/id1234",
            "https://testflight.apple.com/join/ABC123",
        ] {
            assert!(apple_update_url(url).is_some(), "{url}");
        }
        for url in [
            "http://apps.apple.com/app/id1234",
            "https://apps.apple.com.example.org/us/app/omnix/id1234",
            "https://apps.apple.com:444/app/id1234",
            "https://testflight.apple.com/fake/ABC123",
            "https://testflight.apple.com/join/ABC123/extra",
        ] {
            assert!(apple_update_url(url).is_none(), "{url}");
        }
    }
}
