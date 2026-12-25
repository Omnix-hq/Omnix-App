mod source;
mod store;

use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use serde_json::Value;
use std::{sync::Mutex, time::Duration};
use store::{Job, Request, Store, Task, now};
use tauri::{
    AppHandle, Manager, State, Url, Webview, WebviewUrl, WebviewWindow, WebviewWindowBuilder, Wry,
    ipc::{Invoke, InvokeBody},
};
use uuid::Uuid;

const PANEL: &str = "spark";
const PAGE: &str = "spark.html";
const PROFILE: &str = "https://www.omni-x.co.in/api/profile";
// /profile can include a 300,000-character inline avatar. Bound the whole
// response, but deserialize only identity fields and never persist the body.
const MAX_PROFILE_BYTES: usize = 384 * 1024;
const PROFILE_ERROR: &str =
    "Spark couldn’t verify your Omnix profile. Check your connection and try again.";
const AUTH_ERROR: &str = "Return to the signed-in Omnix workspace and reopen Spark.";
const STATE_ERROR: &str = "Spark is unavailable. Restart Omnix and try again.";

pub(crate) struct Spark {
    store: Mutex<Result<Store, &'static str>>,
    session: Mutex<PanelSession>,
    opening: tokio::sync::Mutex<()>,
}

#[derive(Default)]
struct PanelSession {
    generation: u64,
    account: Option<Account>,
}

struct Account {
    id: String,
    expires_at: u64,
}

impl PanelSession {
    fn revoke(&mut self) {
        self.generation += 1;
        self.account = None;
    }

    fn active_account(&self, time: u64) -> Result<&Account, &'static str> {
        self.account
            .as_ref()
            .filter(|account| time < account.expires_at)
            .ok_or(AUTH_ERROR)
    }

    fn may_reveal(&self, generation: u64, time: u64) -> Result<(), &'static str> {
        if self.generation != generation {
            return Err(AUTH_ERROR);
        }
        self.active_account(time).map(|_| ())
    }

    fn authorize(
        &mut self,
        generation: u64,
        account: Account,
        panel_exists: bool,
        time: u64,
    ) -> Result<(), &'static str> {
        if self.generation != generation || time >= account.expires_at {
            return Err(AUTH_ERROR);
        }
        if panel_exists
            && !self
                .active_account(time)
                .is_ok_and(|old| old.id == account.id)
        {
            self.revoke();
            return Err("Spark closed the previous session's panel. Open Spark again.");
        }
        self.account = Some(account);
        Ok(())
    }

    fn expire(&mut self, time: u64) -> bool {
        if self
            .account
            .as_ref()
            .is_some_and(|account| time >= account.expires_at)
        {
            self.revoke();
            return true;
        }
        false
    }
}

impl Spark {
    pub fn init(app: &AppHandle) {
        let store = app
            .path()
            .app_data_dir()
            .map_err(|_| "Spark could not find Omnix's data folder.")
            .and_then(|path| Store::open(&path.join("spark")));
        app.manage(Self {
            store: Mutex::new(store),
            session: Mutex::default(),
            opening: tokio::sync::Mutex::default(),
        });
        tauri::async_runtime::spawn(scheduler(app.clone()));
        tauri::async_runtime::spawn(watch_expiry(app.clone()));
    }

    fn with_store<T>(
        &self,
        f: impl FnOnce(&mut Store) -> Result<T, &'static str>,
    ) -> Result<T, &'static str> {
        let mut store = self.store.lock().map_err(|_| STATE_ERROR)?;
        f(store.as_mut().map_err(|error| *error)?)
    }

    fn for_panel<T>(
        &self,
        webview: &Webview,
        f: impl FnOnce(&str, &mut Store) -> Result<T, &'static str>,
    ) -> Result<T, &'static str> {
        if webview.label() != PANEL
            || webview.window().label() != PANEL
            || !webview.url().is_ok_and(|url| panel_page(&url))
        {
            return Err(AUTH_ERROR);
        }
        let session = self.session.lock().map_err(|_| STATE_ERROR)?;
        session.active_account(now())?;
        self.with_store(|store| f(&session.active_account(now())?.id, store))
    }
}

pub(crate) fn lock_panel(app: &AppHandle) {
    if let Ok(mut session) = app.state::<Spark>().session.lock() {
        session.revoke();
    }
    close_locked_panel(app);
}

fn close_locked_panel(app: &AppHandle) {
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        let spark = handle.state::<Spark>();
        let panel = match spark.session.lock() {
            Ok(session) if session.account.is_some() => None,
            _ => handle.get_webview_window(PANEL),
        };
        if let Some(panel) = panel {
            close_panel(&panel);
        }
    });
}

fn close_panel(panel: &WebviewWindow) {
    let _ = panel.hide();
    let _ = panel.destroy();
}

async fn watch_expiry(app: AppHandle) {
    loop {
        tokio::time::sleep(Duration::from_secs(1)).await;
        let expired = app
            .state::<Spark>()
            .session
            .lock()
            .is_ok_and(|mut session| session.expire(now()));
        if expired {
            close_locked_panel(&app);
        }
    }
}

fn workspace_webview(webview: &Webview, check_page: fn(&Url) -> bool) -> bool {
    webview.label() == "main"
        && webview.window().label() == "main"
        && webview.url().is_ok_and(|url| check_page(&url))
}

fn panel_page(url: &Url) -> bool {
    url == &crate::bundled_page(PAGE)
}

async fn account_for(token: &str, expected: &str) -> Result<Account, &'static str> {
    let expected = Uuid::parse_str(expected).map_err(|_| AUTH_ERROR)?;
    if token.len() > 16_384 {
        return Err(AUTH_ERROR);
    }
    let payload = token.split('.').nth(1).ok_or(AUTH_ERROR)?;
    let payload: Value =
        serde_json::from_slice(&URL_SAFE_NO_PAD.decode(payload).map_err(|_| AUTH_ERROR)?)
            .map_err(|_| AUTH_ERROR)?;
    let expires_at = payload["exp"].as_u64().ok_or(AUTH_ERROR)?.min(now() + 3600);
    if expires_at <= now() {
        return Err(AUTH_ERROR);
    }

    // The JWT payload only supplies a local time limit. Omnix's authenticated profile
    // endpoint validates the bearer and resolves the owner for both sign-in providers.
    let client = source::client()?.build().map_err(|_| AUTH_ERROR)?;
    let mut response = client
        .get(PROFILE)
        .bearer_auth(token)
        .header(reqwest::header::ACCEPT, "application/json")
        .send()
        .await
        .map_err(|_| PROFILE_ERROR)?;
    match response.status() {
        reqwest::StatusCode::OK => (),
        reqwest::StatusCode::UNAUTHORIZED | reqwest::StatusCode::FORBIDDEN => {
            return Err(AUTH_ERROR);
        }
        _ => return Err(PROFILE_ERROR),
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = response.chunk().await.map_err(|_| PROFILE_ERROR)? {
        if bytes.len() + chunk.len() > MAX_PROFILE_BYTES {
            return Err(PROFILE_ERROR);
        }
        bytes.extend_from_slice(&chunk);
    }
    verified_account(&bytes, expected, expires_at)
}

fn verified_account(
    bytes: &[u8],
    expected: Uuid,
    expires_at: u64,
) -> Result<Account, &'static str> {
    #[derive(serde::Deserialize)]
    struct Profile<'a> {
        user_id: Option<&'a str>,
        id: Option<&'a str>,
    }
    let profile: Profile = serde_json::from_slice(bytes).map_err(|_| PROFILE_ERROR)?;
    let id = profile
        .user_id
        .or(profile.id)
        .and_then(|id| Uuid::parse_str(id).ok())
        .filter(|id| *id == expected)
        .ok_or(AUTH_ERROR)?;
    Ok(Account {
        id: id.to_string(),
        expires_at,
    })
}

#[derive(serde::Deserialize)]
struct OpenRequest {
    token: String,
    user: String,
}

pub(crate) fn spark_open(invoke: Invoke<Wry>) {
    use serde::Deserialize;

    let webview = invoke.message.webview();
    // Capture this at IPC dispatch, before a queued verification task can run after a lock.
    let spark = webview.state::<Spark>();
    let generation = match spark.session.lock() {
        Ok(session) => session.generation,
        Err(_) => {
            invoke.resolver.reject(STATE_ERROR);
            return;
        }
    };
    if !workspace_webview(&webview, crate::spark_workspace_page) {
        invoke.resolver.reject(AUTH_ERROR);
        return;
    }
    let InvokeBody::Json(body) = invoke.message.payload() else {
        invoke.resolver.reject("Spark expects an Omnix account.");
        return;
    };
    let Ok(request) = OpenRequest::deserialize(body) else {
        invoke.resolver.reject("Spark expects an Omnix account.");
        return;
    };
    invoke.resolver.respond_async(async move {
        open_panel(webview, generation, request)
            .await
            .map_err(Into::into)
    });
}

async fn open_panel(
    webview: Webview,
    generation: u64,
    request: OpenRequest,
) -> Result<(), &'static str> {
    let app = webview.app_handle().clone();
    let state = app.state::<Spark>();
    let _opening = state.opening.lock().await;
    if state.session.lock().map_err(|_| STATE_ERROR)?.generation != generation {
        return Err(AUTH_ERROR);
    }
    let result = async {
        let account = account_for(&request.token, &request.user).await?;
        if !workspace_webview(&webview, crate::spark_workspace_page) {
            return Err(AUTH_ERROR);
        }
        let existing = app.get_webview_window(PANEL);
        state.session.lock().map_err(|_| STATE_ERROR)?.authorize(
            generation,
            account,
            existing.is_some(),
            now(),
        )?;
        let panel = match existing {
            Some(panel) => panel,
            None => build_panel(&app)?,
        };
        reveal_panel(&app, webview, generation, panel).await
    }
    .await;
    if result.is_err() {
        if let Ok(mut session) = state.session.lock()
            && session.generation == generation
        {
            session.revoke();
        }
        close_locked_panel(&app);
    }
    result
}

fn build_panel(app: &AppHandle) -> Result<WebviewWindow, &'static str> {
    WebviewWindowBuilder::new(app, PANEL, WebviewUrl::App(PAGE.into()))
        .title("Spark")
        .inner_size(980.0, 720.0)
        .min_inner_size(440.0, 480.0)
        .visible(false)
        .on_navigation(panel_page)
        .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny)
        .build()
        .map_err(|_| STATE_ERROR)
}

async fn reveal_panel(
    app: &AppHandle,
    webview: Webview,
    generation: u64,
    panel: WebviewWindow,
) -> Result<(), &'static str> {
    let (send, receive) = tokio::sync::oneshot::channel();
    let handle = app.clone();
    app.run_on_main_thread(move || {
        let result = (|| {
            if !workspace_webview(&webview, crate::spark_workspace_page) {
                return Err(AUTH_ERROR);
            }
            let spark = handle.state::<Spark>();
            let session = spark.session.lock().map_err(|_| STATE_ERROR)?;
            session.may_reveal(generation, now())?;
            panel.show().map_err(|_| STATE_ERROR)?;
            panel.set_focus().map_err(|_| STATE_ERROR)
        })();
        let _ = send.send(result);
    })
    .map_err(|_| STATE_ERROR)?;
    receive.await.map_err(|_| STATE_ERROR)?
}

#[tauri::command]
pub(crate) fn spark_lock(webview: Webview) {
    if workspace_webview(&webview, crate::workspace_origin) {
        lock_panel(webview.app_handle());
    }
}

#[tauri::command]
pub(crate) fn spark_request(
    webview: Webview,
    state: State<'_, Spark>,
    request: Request,
) -> Result<Vec<Task>, &'static str> {
    state.for_panel(&webview, |owner, store| {
        store.request(owner, request, now())
    })
}

#[derive(serde::Serialize)]
pub(crate) struct SparkStatus {
    scheduler_storage_blocked: bool,
}

#[tauri::command]
pub(crate) fn spark_status(
    webview: Webview,
    state: State<'_, Spark>,
) -> Result<SparkStatus, &'static str> {
    state.for_panel(&webview, |owner, store| {
        Ok(SparkStatus {
            scheduler_storage_blocked: store.scheduler_storage_blocked(owner),
        })
    })
}

#[tauri::command]
pub(crate) fn spark_open_source(
    webview: Webview,
    state: State<'_, Spark>,
    id: String,
    index: usize,
) -> Result<(), &'static str> {
    state.for_panel(&webview, |owner, store| {
        let url = source::validate(store.source_url(owner, &id, index)?)?;
        open::that_detached(url.as_str())
            .map_err(|_| "Spark could not open this source in your browser.")
    })
}

fn active(app: &AppHandle, job: &Job) -> bool {
    app.state::<Spark>()
        .with_store(|store| Ok(store.active(job, now())))
        .unwrap_or(false)
}

async fn scheduler(app: AppHandle) {
    let mut reported = false;
    loop {
        let state = app.state::<Spark>();
        let result = match state.with_store(|store| store.claim(now())) {
            Ok(Some(job)) => {
                let job = std::sync::Arc::new(job);
                let read = job.clone();
                let worker_app = app.clone();
                let worker = tokio::spawn(async move {
                    source::read(&read.url, || active(&worker_app, &read)).await
                });
                while !worker.is_finished() && active(&app, &job) {
                    tokio::time::sleep(Duration::from_millis(200)).await;
                }
                if !active(&app, &job) {
                    worker.abort();
                    let _ = worker.await;
                    Ok(())
                } else {
                    let result = worker.await.unwrap_or(Err(source::ReadError::Temporary));
                    state.with_store(|store| store.finish(&job, result, now()))
                }
            }
            Ok(None) => {
                tokio::time::sleep(Duration::from_secs(1)).await;
                Ok(())
            }
            Err(error) => Err(error),
        };
        if let Err(error) = result {
            if !reported {
                eprintln!("Spark scheduler: {error}");
            }
            reported = true;
            tokio::time::sleep(Duration::from_secs(2)).await;
        } else {
            reported = false;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn account(id: &str, expires_at: u64) -> Account {
        Account {
            id: id.into(),
            expires_at,
        }
    }

    #[test]
    fn large_profile_avatars_do_not_block_matching_accounts() {
        let user = Uuid::new_v4();
        let other = Uuid::new_v4();
        let profile = serde_json::to_vec(&serde_json::json!({
            "user_id": user.to_string(), "id": other.to_string(),
            "avatar_url": "a".repeat(300_000),
        }))
        .unwrap();
        assert!(profile.len() <= MAX_PROFILE_BYTES);
        assert_eq!(
            verified_account(&profile, user, 60).unwrap().id,
            user.to_string()
        );
        assert!(matches!(
            verified_account(&profile, other, 60),
            Err(AUTH_ERROR)
        ));
        assert!(verified_account(b"{}", user, 60).is_err());
    }

    #[test]
    fn only_the_bundled_spark_page_can_use_panel_commands() {
        let page = crate::bundled_page(PAGE);
        assert!(panel_page(&page));
        assert!(!panel_page(&page.join("sign-in.html").unwrap()));
        assert!(!panel_page(&page.join("?external=1").unwrap()));
        assert!(!panel_page(
            &Url::parse("https://www.omni-x.co.in/spark.html").unwrap()
        ));
    }

    #[test]
    fn lock_invalidates_an_open_waiting_for_profile_verification() {
        let mut session = PanelSession::default();
        let opening = session.generation;
        session.revoke();

        assert_eq!(
            session.authorize(opening, account("old", 60), false, 20),
            Err(AUTH_ERROR)
        );
        assert!(session.active_account(20).is_err());
        session
            .authorize(session.generation, account("new", 60), false, 20)
            .unwrap();
        assert_eq!(session.active_account(20).unwrap().id, "new");
    }

    #[test]
    fn lock_prevents_revealing_a_panel_created_for_the_previous_session() {
        let mut session = PanelSession::default();
        let opening = session.generation;
        session
            .authorize(opening, account("old", 60), false, 20)
            .unwrap();
        assert!(session.may_reveal(opening, 20).is_ok());

        session.revoke();
        assert!(session.may_reveal(opening, 20).is_err());
        session
            .authorize(session.generation, account("new", 60), false, 20)
            .unwrap();
        assert!(session.may_reveal(opening, 20).is_err());
    }

    #[test]
    fn a_live_panel_cannot_be_reused_for_a_different_owner() {
        let mut session = PanelSession::default();
        session.authorize(0, account("old", 60), false, 20).unwrap();

        assert!(session.authorize(0, account("new", 60), true, 20).is_err());
        assert!(session.active_account(20).is_err());
        assert!(
            session
                .authorize(session.generation, account("new", 60), true, 20)
                .is_err()
        );
        session
            .authorize(session.generation, account("new", 60), false, 20)
            .unwrap();
        assert_eq!(session.active_account(20).unwrap().id, "new");
    }

    #[test]
    fn expiry_rejects_requests_and_revokes_pending_opens() {
        let mut session = PanelSession::default();
        assert_eq!(
            session.authorize(0, account("owner", 30), false, 30),
            Err(AUTH_ERROR)
        );
        session
            .authorize(0, account("owner", 30), false, 20)
            .unwrap();
        session
            .authorize(0, account("owner", 60), true, 25)
            .unwrap();
        assert!(!session.expire(30));
        assert!(session.active_account(59).is_ok());
        assert!(session.active_account(60).is_err());
        assert!(session.expire(60));
        assert!(!session.expire(61));
        assert_eq!(
            session.authorize(0, account("owner", 90), false, 61),
            Err(AUTH_ERROR)
        );
    }
}
