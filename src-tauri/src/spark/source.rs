use reqwest::{ClientBuilder, StatusCode, redirect::Policy};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{net::IpAddr, time::Duration};
use tauri::Url;

const MAX_BODY: usize = 1024 * 1024;
const DEADLINE: Duration = Duration::from_secs(12);

pub(super) fn client() -> Result<ClientBuilder, &'static str> {
    let tls = crate::app_update::public_tls_config().ok_or("TLS is unavailable.")?;
    Ok(reqwest::Client::builder()
        .tls_backend_preconfigured(tls)
        .https_only(true)
        .no_proxy()
        .redirect(Policy::none())
        .retry(reqwest::retry::never())
        .timeout(DEADLINE)
        .user_agent(concat!("Omnix-Spark/", env!("CARGO_PKG_VERSION"))))
}

pub(super) fn validate(raw: &str) -> Result<Url, &'static str> {
    const INVALID: &str =
        "Use public HTTPS source URLs without credentials, ports, queries or fragments.";
    let raw = raw.trim();
    if raw.len() > 1024
        || !raw.starts_with("https://")
        || raw.contains(['\\', '@'])
        || raw.bytes().any(|byte| byte.is_ascii_control())
    {
        return Err(INVALID);
    }
    let url = Url::parse(raw).map_err(|_| INVALID)?;
    let host = url.domain().ok_or(INVALID)?;
    let authority = raw["https://".len()..]
        .split(['/', '?', '#'])
        .next()
        .ok_or(INVALID)?;
    if authority.is_empty()
        || authority.contains(':')
        || url.query().is_some()
        || url.fragment().is_some()
        || !host.contains('.')
        || host.ends_with('.')
        || host == "home.arpa"
        || [
            ".local",
            ".localhost",
            ".internal",
            ".home.arpa",
            ".onion",
            ".test",
            ".invalid",
        ]
        .iter()
        .any(|suffix| host.ends_with(suffix))
    {
        return Err(INVALID);
    }
    Ok(url)
}

fn public_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(ip) => !matches!(
            ip.octets(),
            [0 | 10 | 127 | 224..=255, ..]
                | [100, 64..=127, ..]
                | [169, 254, ..]
                | [172, 16..=31, ..]
                | [192, 0, 0 | 2, _]
                | [192, 88, 99, _]
                | [192, 168, ..]
                | [198, 18 | 19, ..]
                | [198, 51, 100, _]
                | [203, 0, 113, _]
        ),
        IpAddr::V6(ip) => {
            matches!(ip.segments(), [0x2000..=0x3ffe, ..])
                && !matches!(
                    ip.segments(),
                    [0x2001, 0..=0x01ff | 0x0db8, ..] | [0x2002, ..]
                )
        }
    }
}

#[derive(Clone, Deserialize, Serialize)]
pub(super) struct Evidence {
    pub digest: [u8; 32],
    pub bytes: usize,
}

#[derive(Clone, Copy)]
pub(super) enum ReadError {
    Policy,
    Temporary,
    RateLimited,
    Redirect,
    Http,
    TooLarge,
    Unsupported,
}

impl ReadError {
    pub fn message(self) -> &'static str {
        match self {
            Self::Policy => "Source blocked by the public HTTPS policy.",
            Self::Temporary => "The source did not respond in time or was temporarily unavailable.",
            Self::RateLimited => {
                "The source rate-limited the check. Review its usage limits before running again."
            }
            Self::Redirect => {
                "The source redirected. Create a task using its final public HTTPS URL."
            }
            Self::Http => "The source returned an HTTP error.",
            Self::TooLarge => "The source exceeded the 1 MiB limit.",
            Self::Unsupported => "The source did not return HTML, plain text, XML or JSON.",
        }
    }
}

pub(super) async fn read(url: &str, authorized: impl Fn() -> bool) -> Result<Evidence, ReadError> {
    tokio::time::timeout(DEADLINE, read_source(url, authorized))
        .await
        .unwrap_or(Err(ReadError::Temporary))
}

async fn read_source(raw: &str, authorized: impl Fn() -> bool) -> Result<Evidence, ReadError> {
    let url = validate(raw).map_err(|_| ReadError::Policy)?;
    let host = url.domain().ok_or(ReadError::Policy)?;
    check_authorization(&authorized)?;
    // Connect using the checked addresses while retaining the hostname for TLS verification.
    let addresses: Vec<_> = tokio::net::lookup_host((format!("{host}."), 443))
        .await
        .map_err(|_| ReadError::Temporary)?
        .collect();
    check_authorization(&authorized)?;
    if addresses.is_empty() || addresses.iter().any(|address| !public_ip(address.ip())) {
        return Err(ReadError::Policy);
    }

    let client = client()
        .and_then(|builder| {
            builder
                .resolve_to_addrs(host, &addresses)
                .build()
                .map_err(|_| "HTTP client unavailable.")
        })
        .map_err(|_| ReadError::Temporary)?;
    check_authorization(&authorized)?;
    let response = client.get(url)
        .header(reqwest::header::ACCEPT, "text/html,text/plain,application/xml,application/json,application/rss+xml,application/atom+xml")
        .send()
        .await
        .map_err(|_| ReadError::Temporary)?;
    read_response(response, authorized).await
}

fn check_authorization(authorized: &impl Fn() -> bool) -> Result<(), ReadError> {
    if !authorized() {
        return Err(ReadError::Policy);
    }
    Ok(())
}

async fn read_response(
    mut response: reqwest::Response,
    authorized: impl Fn() -> bool,
) -> Result<Evidence, ReadError> {
    check_authorization(&authorized)?;
    let status = response.status();
    if status.is_redirection() {
        return Err(ReadError::Redirect);
    }
    if status == StatusCode::TOO_MANY_REQUESTS
        || response
            .headers()
            .contains_key(reqwest::header::RETRY_AFTER)
    {
        return Err(ReadError::RateLimited);
    }
    if status.is_server_error() || status == StatusCode::REQUEST_TIMEOUT {
        return Err(ReadError::Temporary);
    }
    if status != StatusCode::OK {
        return Err(ReadError::Http);
    }
    let kind = response
        .headers()
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|value| value.to_str().ok())
        .and_then(|value| value.split(';').next())
        .unwrap_or("")
        .trim()
        .to_ascii_lowercase();
    if !matches!(
        kind.as_str(),
        "text/html"
            | "text/plain"
            | "text/xml"
            | "application/xml"
            | "application/json"
            | "application/rss+xml"
            | "application/atom+xml"
            | "application/xhtml+xml"
    ) {
        return Err(ReadError::Unsupported);
    }
    if response
        .content_length()
        .is_some_and(|length| length > MAX_BODY as u64)
    {
        return Err(ReadError::TooLarge);
    }

    let mut hash = Sha256::new();
    let mut bytes = 0;
    loop {
        let chunk = response.chunk().await;
        check_authorization(&authorized)?;
        let Some(chunk) = chunk.map_err(|_| ReadError::Temporary)? else {
            break;
        };
        bytes += chunk.len();
        if bytes > MAX_BODY {
            return Err(ReadError::TooLarge);
        }
        hash.update(chunk);
    }
    Ok(Evidence {
        digest: hash.finalize().into(),
        bytes,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scope_accepts_only_named_public_https_sources() {
        assert_eq!(
            validate(" https://www.example.org/feed ").unwrap().as_str(),
            "https://www.example.org/feed"
        );
        for source in [
            "https://www.example.org:443/feed",
            "https:///www.example.org/feed",
            "https://www.examp\nle.org/feed",
            "https://www.example.org/?access_token=secret",
            "https://www.example.org/#anchor",
            "https://someone@www.example.org/",
            "http://www.example.org",
            "https://127.1/",
            "https://[::1]/",
            "https://printer.local",
            "https://home.arpa/",
            "https://localhost",
            "https://www.example.org./",
        ] {
            assert!(validate(source).is_err(), "{source}");
        }
    }

    #[test]
    fn revocation_during_body_read_discards_the_evidence() {
        let response = || {
            tauri::http::Response::builder()
                .header(reqwest::header::CONTENT_TYPE, "text/plain")
                .body("release notes")
                .unwrap()
                .into()
        };
        let runtime = tokio::runtime::Builder::new_current_thread()
            .build()
            .unwrap();

        let evidence = runtime
            .block_on(read_response(response(), || true))
            .unwrap_or_else(|error| panic!("{}", error.message()));
        assert_eq!(evidence.bytes, "release notes".len());

        // Revoke at the next authorization check after headers, then after the data chunk.
        for revoke_at in [2, 3] {
            let checks = std::cell::Cell::new(0);
            let result = runtime.block_on(read_response(response(), || {
                checks.set(checks.get() + 1);
                checks.get() < revoke_at
            }));
            assert!(matches!(result, Err(ReadError::Policy)));
        }
    }

    #[test]
    fn worker_restricts_connections_to_public_addresses() {
        for address in [
            "0.0.0.0",
            "10.0.0.1",
            "100.64.0.1",
            "127.0.0.1",
            "169.254.169.254",
            "172.31.0.1",
            "192.168.0.1",
            "198.19.1.1",
            "203.0.113.1",
            "224.0.0.1",
            "::1",
            "::ffff:10.0.0.1",
            "fc00::1",
            "fe80::1",
            "64:ff9b::a00:1",
            "2001:db8::1",
            "2002:a00:1::1",
            "3fff::1",
        ] {
            assert!(!public_ip(address.parse().unwrap()), "{address}");
        }
        assert!(public_ip("8.8.8.8".parse().unwrap()));
        assert!(public_ip("2606:4700::1111".parse().unwrap()));
    }

    #[test]
    #[ignore = "checks a public HTTPS source over the network"]
    fn reads_public_https_with_the_production_worker() {
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap();
        let evidence = runtime
            .block_on(read("https://example.org/", || true))
            .unwrap_or_else(|error| panic!("{}", error.message()));
        assert!((1..=MAX_BODY).contains(&evidence.bytes));
    }
}
