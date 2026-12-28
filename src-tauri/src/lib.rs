use tauri::{Manager, Url, WebviewUrl, WebviewWindowBuilder};
use std::sync::{Arc, Mutex};

mod app_update;

#[cfg(any(desktop, mobile, test))]
mod chrome_auth;
#[cfg(desktop)]
mod desktop_auth;
#[cfg(desktop)]
mod spark;
#[cfg(target_os = "ios")]
mod ios;

fn native_ui_script() -> String {
    use base64::{Engine, engine::general_purpose::STANDARD};

    let brand = format!(
        "url(data:image/svg+xml;base64,{})",
        STANDARD.encode(include_bytes!("../icons/omnix-web.svg")),
    );
    let installer = include_str!("desktop_ui.js");
    let css = include_str!("desktop_ui.css");
    #[cfg(mobile)]
    let css = [css, include_str!("mobile_ui.css")].join("\n");
    let css = serde_json::to_string(&css.replace("__OMNIX_WEB_LOGO__", &brand))
        .expect("app stylesheet");
    let icons = include_str!("desktop_icons.js");
    let views = include_str!("desktop_views.js");
    #[cfg(mobile)]
    let mobile = include_str!("mobile_views.js");
    #[cfg(mobile)]
    let views = format!("(() => {{ {views}\n{mobile}\nreturn mobileViews; }})()");
    let settings = include_str!("desktop_settings_view.js");
    let data = include_str!("desktop_data.js");
    let api = include_str!("native_api.js");
    let auth = include_str!("desktop_auth_ui.js");
    let auth_css = include_str!("desktop_auth_ui.css");
    #[cfg(mobile)]
    let auth_css = [auth_css, include_str!("mobile_auth_ui.css")].join("\n");
    let auth_css = serde_json::to_string(&auth_css.replace("__OMNIX_WEB_LOGO__", &brand))
        .expect("auth stylesheet");
    #[cfg(desktop)]
    let font = STANDARD.encode(include_bytes!("desktop_inter.woff2"));
    #[cfg(mobile)]
    let font = "";
    #[cfg(mobile)]
    let control = CONTROL_ACTION;
    #[cfg(not(mobile))]
    let control = "";
    #[cfg(mobile)]
    let resume = include_str!("mobile_resume.js");
    #[cfg(not(mobile))]
    let resume = "null";
    let platform = std::env::consts::OS;
    let version = env!("CARGO_PKG_VERSION");
    format!("({installer})({css}, (() => {{ {icons}\nreturn icons; }})(), ({views}), ({settings}), ({data}), ({api}), () => ({auth})({auth_css}, '{platform}'), '{font}', '{platform}', '{control}', ({resume}), '{version}');")
}

const APP_URL: &str = "https://www.omni-x.co.in/chat";
const HOME_URL: &str = "https://www.omni-x.co.in/dashboard";
#[cfg(any(desktop, mobile))]
const LOGIN_URL: &str = "https://www.omni-x.co.in/login?redirect=%2Fchat";
const BROWSER_ACTION: &str = "https://www.omni-x.co.in/.well-known/omnix-open-browser";

fn is_browser_action(url: &Url) -> bool {
    url.as_str() == BROWSER_ACTION
}

fn website_destination(url: &Url) -> Option<&'static str> {
    match url.as_str() {
        "https://www.omni-x.co.in/.well-known/omnix-web/settings" =>
            Some("https://www.omni-x.co.in/settings"),
        "https://www.omni-x.co.in/.well-known/omnix-web/settings/workspace" =>
            Some("https://www.omni-x.co.in/settings/workspace"),
        "https://www.omni-x.co.in/.well-known/omnix-web/settings/terms" =>
            Some("https://www.omni-x.co.in/settings/terms"),
        _ => None,
    }
}

#[cfg(any(mobile, test))]
const CONTROL_ACTION: &str = "https://www.omni-x.co.in/.well-known/omnix-control";
#[cfg(any(mobile, test))]
const CONTROL_INBOX_ACTION: &str = "https://www.omni-x.co.in/.well-known/omnix-control/inbox";

#[cfg(any(mobile, test))]
fn control_action(url: &Url) -> Option<&'static str> {
    match url.as_str() {
        CONTROL_ACTION => Some(CONTROL_ACTION),
        CONTROL_INBOX_ACTION => Some(CONTROL_INBOX_ACTION),
        _ => None,
    }
}

fn can_open_web_page(url: &Url) -> bool {
    url.scheme() == "https"
        && !requires_system_browser(url)
        && !is_browser_action(url)
        && url.as_str() != app_update::ACTION_URL
        && url.as_str() != app_update::HELP_URL
        && website_destination(url).is_none()
}

fn can_navigate(url: &Url) -> bool {
    match url.scheme() {
        "https" => can_open_web_page(url),
        "tauri" => url.host_str() == Some("localhost"),
        // Windows and Android use an HTTP origin for the bundled help screen.
        "http" => url.host_str() == Some("tauri.localhost"),
        _ => false,
    }
}

fn integration_authorization(url: &Url) -> bool {
    url.scheme() == "https" && url.port().is_none()
        && url.username().is_empty() && url.password().is_none()
        && matches!((url.host_str(), url.path()),
            (Some("github.com"), "/login/oauth/authorize")
            | (Some("slack.com"), "/oauth/v2/authorize")
            | (Some("accounts.google.com"), "/o/oauth2/v2/auth"))
        && url.query_pairs().any(|(key, value)| key == "state" && !value.is_empty())
}

#[cfg(desktop)]
fn workspace_origin(url: &Url) -> bool {
    url.origin() == Url::parse(HOME_URL).expect("workspace URL").origin()
}

#[cfg(desktop)]
fn spark_workspace_page(url: &Url) -> bool {
    workspace_origin(url)
        && (matches!(
            url.path(),
            "/dashboard" | "/chat" | "/search" | "/notifications" | "/conversations" |
            "/decisions" | "/tasks" | "/initiatives" | "/sources" | "/integrations" |
            "/team" | "/analytics" | "/history" | "/workspace" | "/settings" | "/github" |
            "/github/issues" | "/github/pulls" |
            "/files" | "/mentions" | "/onboarding"
        ) || url.path().starts_with("/settings/"))
}

fn requires_system_browser(url: &Url) -> bool {
    url.host_str() == Some("accounts.google.com")
}

fn bundled_page(path: &str) -> Url {
    let origin = if cfg!(any(target_os = "windows", target_os = "android")) {
        "http://tauri.localhost"
    } else {
        "tauri://localhost"
    };
    Url::parse(&format!("{origin}/{path}")).expect("bundled URL")
}

fn show_sign_in_help<R: tauri::Runtime>(app: &tauri::AppHandle<R>) -> tauri::Result<()> {
    if let Some(window) = app.get_webview_window("main") {
        let page = if cfg!(target_os = "android") {
            "browser-sign-in.html"
        } else {
            "sign-in.html"
        };
        window.navigate(bundled_page(page))?;
    }
    Ok(())
}

#[cfg(target_os = "android")]
struct BrowserWorkspace<R: tauri::Runtime> {
    plugin: tauri::plugin::PluginHandle<R>,
    signing_in: std::sync::atomic::AtomicBool,
}

#[cfg(target_os = "android")]
fn run_browser_action(app: tauri::AppHandle, command: &'static str, url: impl Into<String>) {
    let url = url.into();
    tauri::async_runtime::spawn(async move {
        let browser = app.state::<BrowserWorkspace<tauri::Wry>>();
        let args = if command == "openControl" {
            serde_json::json!({
                "identityScript": include_str!("control_identity.js"),
                "showInbox": url == CONTROL_INBOX_ACTION,
            })
        } else {
            serde_json::json!({ "url": url })
        };
        if let Err(error) = browser
            .plugin
            .run_mobile_plugin_async::<()>(command, args)
            .await
        {
            eprintln!("Could not open the requested screen: {error}");
        }
    });
}

#[cfg(target_os = "android")]
fn sign_in_with_chrome(app: tauri::AppHandle, challenge: String) {
    use std::sync::atomic::Ordering;

    tauri::async_runtime::spawn(async move {
        let browser = app.state::<BrowserWorkspace<tauri::Wry>>();
        if browser.signing_in.swap(true, Ordering::AcqRel) {
            return;
        }
        let request = chrome_auth::browser_request(&challenge, chrome_auth::MOBILE_CALLBACK);
        let result = browser
            .plugin
            .run_mobile_plugin_async::<Option<String>>(
                "signIn",
                serde_json::json!({ "url": request.as_str(), "callback": chrome_auth::MOBILE_CALLBACK }),
            )
            .await;
        browser.signing_in.store(false, Ordering::Release);
        let callback = match result {
            Ok(Some(uri)) => chrome_auth::web_callback(&uri, chrome_auth::MOBILE_CALLBACK),
            Ok(None) => None,
            Err(_) => {
                eprintln!("Chrome sign-in could not complete");
                None
            }
        };
        if let Some(window) = app.get_webview_window("main") {
            let destination =
                callback.unwrap_or_else(|| Url::parse(LOGIN_URL).expect("Omnix login URL"));
            if window.navigate(destination).is_err() {
                eprintln!("Could not return to Omnix after Chrome sign-in");
            }
        }
    });
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let builder = tauri::Builder::default();
    #[cfg(desktop)]
    let builder = {
        let commands: fn(tauri::ipc::Invoke<tauri::Wry>) -> bool = tauri::generate_handler![
            spark::spark_lock,
            spark::spark_request,
            spark::spark_status,
            spark::spark_open_source,
        ];
        builder
            .manage(desktop_auth::DesktopSignIn::default())
            .invoke_handler(move |invoke| {
                if invoke.message.command() == "spark_open" {
                    spark::spark_open(invoke);
                    true
                } else {
                    commands(invoke)
                }
            })
    };
    #[cfg(target_os = "android")]
    let builder = builder.plugin(
        tauri::plugin::Builder::<_, ()>::new("browser-workspace")
            .setup(|app, api| {
                app.manage(BrowserWorkspace {
                    plugin: api.register_android_plugin(
                        "in.co.omnix.workspace",
                        "BrowserWorkspacePlugin",
                    )?,
                    signing_in: Default::default(),
                });
                Ok(())
            })
            .build(),
    );
    builder
        .setup(|app| {
            #[cfg(desktop)]
            spark::Spark::init(app.handle());
            let mut config = app
                .config()
                .app
                .windows
                .first()
                .expect("Omnix window configuration")
                .clone();
            config.url = WebviewUrl::External(HOME_URL.parse()?);
            let handle = app.handle().clone();
            let update = Arc::new(Mutex::new(None::<app_update::AvailableUpdate>));
            let page_update = update.clone();
            #[cfg(any(desktop, target_os = "ios"))]
            let action_update = update.clone();
            let builder = WebviewWindowBuilder::from_config(app, &config)?;
            #[cfg(target_os = "macos")]
            let builder = builder.title_bar_style(tauri::TitleBarStyle::Overlay).hidden_title(true);
            let builder = builder
                .initialization_script(native_ui_script())
                .on_navigation(move |url| {
                    #[cfg(any(desktop, mobile))]
                    if let Some(challenge) = chrome_auth::google_challenge(url) {
                        #[cfg(desktop)]
                        {
                            spark::lock_panel(&handle);
                            desktop_auth::start(handle.clone(), challenge);
                        }
                        #[cfg(target_os = "android")]
                        sign_in_with_chrome(handle.clone(), challenge);
                        #[cfg(target_os = "ios")]
                        ios::sign_in(handle.clone(), &challenge);
                        return false;
                    }
                    if let Some(destination) = website_destination(url)
                        .or_else(|| integration_authorization(url).then_some(url.as_str())) {
                        #[cfg(desktop)]
                        if open::that_detached(destination).is_err() {
                            eprintln!("Could not open Omnix settings in the browser");
                        }
                        #[cfg(target_os = "android")]
                        run_browser_action(handle.clone(), "openWebsite", destination);
                        #[cfg(target_os = "ios")]
                        ios::open_website(destination);
                        return false;
                    }
                    if url.as_str() == app_update::ACTION_URL {
                        #[cfg(desktop)]
                        if let Some(destination) = action_update.lock().ok()
                            .and_then(|value| value.as_ref().map(|update| update.release_url.clone()))
                            && open::that_detached(destination).is_err()
                        {
                            eprintln!("Could not open the Omnix release page");
                        }
                        #[cfg(target_os = "android")]
                        run_browser_action(handle.clone(), "showAppUpdates", "");
                        #[cfg(target_os = "ios")]
                        if let Some(destination) = action_update.lock().ok()
                            .and_then(|value| value.as_ref()?.apple_url.clone()) {
                            ios::open_website(destination.as_str());
                        }
                        return false;
                    }
                    if url.as_str() == app_update::HELP_URL {
                        #[cfg(target_os = "ios")]
                        {
                            let testflight = action_update.lock().ok()
                                .is_some_and(|value| value.as_ref().is_some_and(|update| update.apple_channel() == "testflight"));
                            ios::open_website(if testflight {
                                "https://testflight.apple.com/"
                            } else {
                                "https://support.apple.com/en-us/102629"
                            });
                        }
                        return false;
                    }
                    #[cfg(mobile)]
                    if let Some(action) = control_action(url) {
                        #[cfg(target_os = "android")]
                        run_browser_action(handle.clone(), "openControl", action);
                        #[cfg(target_os = "ios")]
                        ios::open_control(action == CONTROL_INBOX_ACTION);
                        return false;
                    }
                    #[cfg(desktop)]
                    if url == &bundled_page(desktop_auth::CANCEL_PATH) {
                        handle.state::<desktop_auth::DesktopSignIn>().cancel();
                        return false;
                    }
                    #[cfg(desktop)]
                    if url == &bundled_page(desktop_auth::REOPEN_PATH) {
                        handle.state::<desktop_auth::DesktopSignIn>().reopen();
                        return false;
                    }
                    if url.as_str() == "https://www.omni-x.co.in/.well-known/omnix-desktop-help" {
                        let app = handle.clone();
                        let _ = handle.run_on_main_thread(move || {
                            if let Some(window) = app.get_webview_window("main") {
                                let _ = window.navigate(bundled_page("desktop-offline.html"));
                            }
                        });
                        return false;
                    }
                    #[cfg(mobile)]
                    if is_browser_action(url) {
                        #[cfg(target_os = "android")]
                        run_browser_action(handle.clone(), "openWorkspace", APP_URL);
                        #[cfg(target_os = "ios")]
                        ios::open_website(APP_URL);
                        return false;
                    }
                    if requires_system_browser(url) {
                        let handle = handle.clone();
                        let _ = handle.clone().run_on_main_thread(move || {
                            if let Err(error) = show_sign_in_help(&handle) {
                                eprintln!("Could not display sign-in help: {error}");
                            }
                        });
                    }
                    #[cfg(desktop)]
                    if workspace_origin(url) && matches!(url.path(), "/login" | "/logout" | "/register") {
                        spark::lock_panel(&handle);
                    }
                    can_navigate(url)
                });
            let builder = builder.on_page_load(move |webview, event| {
                #[cfg(desktop)]
                if event.event() == tauri::webview::PageLoadEvent::Started {
                    spark::lock_panel(webview.app_handle());
                }
                if event.event() == tauri::webview::PageLoadEvent::Finished
                    && event.url().origin() == Url::parse(APP_URL).expect("workspace URL").origin()
                {
                    #[cfg(target_os = "android")]
                    {
                        // Android can omit document-start injection after a server redirect.
                        let _ = webview.eval(native_ui_script());
                        run_browser_action(webview.app_handle().clone(), "syncAppUpdates", "");
                        if event.url().path() == "/dashboard" {
                            run_browser_action(webview.app_handle().clone(), "showOfflineWorkspace", HOME_URL);
                        }
                    }
                    if let Some(update) = page_update.lock().ok().and_then(|value| value.clone()) {
                        let _ = webview.eval(update_script(&update));
                    }
                    #[cfg(debug_assertions)]
                    match event.url().path() {
                        "/login" => eprintln!("Omnix sign-in loaded"),
                        "/chat" | "/dashboard" => eprintln!("Omnix workspace loaded"),
                        _ => {}
                    }
                }
            });
            #[cfg(desktop)]
            let builder = desktop_menu(app.handle(), builder)?.on_new_window(|url, _| {
                if can_open_web_page(&url) {
                    tauri::webview::NewWindowResponse::Allow
                } else {
                    tauri::webview::NewWindowResponse::Deny
                }
            });
            let window = builder.build()?;
            #[cfg(desktop)]
            {
                let app = window.app_handle().clone();
                window.on_window_event(move |event| {
                    if matches!(event, tauri::WindowEvent::Destroyed) {
                        spark::lock_panel(&app);
                    }
                });
            }
            if let Some(asset) = app_update::asset_name() {
                tauri::async_runtime::spawn(async move {
                    let Some(available) = app_update::check(asset).await else { return };
                    if let Ok(mut value) = update.lock() {
                        *value = Some(available.clone());
                    }
                    let _ = window.eval(update_script(&available));
                });
            }
            Ok(())
        })
        .run(app_context())
        .expect("could not start Omnix");
}

fn app_context() -> tauri::Context<tauri::Wry> {
    tauri::generate_context!()
}

fn update_script(update: &app_update::AvailableUpdate) -> String {
    let notes = serde_json::to_string(&update.notes).expect("update notes");
    format!(
        "if (location.origin === 'https://www.omni-x.co.in') {{ window.omnixAvailableUpdate = '{}'; window.omnixUpdateChannel = '{}'; window.omnixUpdateNotes = {notes}; window.dispatchEvent(new Event('omnix-app-update')); }}",
        update.version, update.apple_channel(),
    )
}

#[cfg(desktop)]
fn desktop_menu<'a, R: tauri::Runtime>(
    handle: &tauri::AppHandle<R>,
    builder: WebviewWindowBuilder<'a, R, tauri::App<R>>,
) -> tauri::Result<WebviewWindowBuilder<'a, R, tauri::App<R>>> {
    use tauri::menu::{Menu, MenuItem, Submenu};
    let workspace = MenuItem::with_id(handle, "workspace", "Open Workspace", true, None::<&str>)?;
    let reload = MenuItem::with_id(handle, "reload", "Reload", true, Some("CmdOrCtrl+R"))?;
    let help = MenuItem::with_id(
        handle,
        "connection-help",
        "Connection Help",
        true,
        None::<&str>,
    )?;
    let menu = Menu::default(handle)?;
    menu.append(&Submenu::with_items(
        handle,
        "Workspace",
        true,
        &[&workspace, &reload, &help],
    )?)?;
    Ok(builder.menu(menu).on_menu_event(|window, event| {
        let Some(webview) = window.get_webview_window("main") else {
            return;
        };
        if matches!(event.id().as_ref(), "workspace" | "connection-help") {
            let state = window.state::<desktop_auth::DesktopSignIn>();
            if state.cancel() {
                return;
            }
        }
        let result = match event.id().as_ref() {
            "workspace" => webview.navigate(Url::parse(HOME_URL).expect("workspace URL")),
            "reload" => webview.reload(),
            "connection-help" => webview.navigate(bundled_page("desktop-offline.html")),
            _ => return,
        };
        if let Err(error) = result {
            eprintln!("Workspace menu action failed: {error}");
        }
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn destination_is_the_authenticated_omnix_entry_point() {
        let url = Url::parse(APP_URL).unwrap();
        assert_eq!(url.scheme(), "https");
        assert_eq!(url.host_str(), Some("www.omni-x.co.in"));
        assert_eq!(url.path(), "/chat");
        assert!(can_navigate(&url));
    }

    #[test]
    fn provider_authorization_is_limited_to_the_expected_paths() {
        for target in ["https://github.com/login/oauth/authorize?state=test",
                       "https://slack.com/oauth/v2/authorize?state=test",
                       "https://accounts.google.com/o/oauth2/v2/auth?state=test"] {
            assert!(integration_authorization(&Url::parse(target).unwrap()));
        }
        for target in ["https://slack.com/oauth/v2/authorize",
                       "https://github.com.example.com/login/oauth/authorize?state=test",
                       "https://slack.com/other?state=test"] {
            assert!(!integration_authorization(&Url::parse(target).unwrap()));
        }
    }

    #[test]
    fn webview_blocks_disallowed_oauth_and_insecure_local_file_navigation() {
        for target in [
            "https://accounts.google.com/o/oauth2/v2/auth",
            "http://www.omni-x.co.in",
            "file:///etc/hosts",
            "data:text/html,example",
            "omnix://open",
        ] {
            assert!(!can_navigate(&Url::parse(target).unwrap()));
        }
    }

    #[test]
    fn bundled_sign_in_help_is_available_on_each_platform_origin() {
        for target in [
            "tauri://localhost/sign-in.html",
            "http://tauri.localhost/sign-in.html",
        ] {
            assert!(can_navigate(&Url::parse(target).unwrap()));
        }
    }

    #[test]
    fn desktop_bundle_does_not_expose_control() {
        assert!(!native_ui_script().contains("Omnix Control"));
        assert!(!native_ui_script().contains("/.well-known/omnix-control"));
    }

    #[cfg(desktop)]
    #[test]
    fn spark_opens_from_workspace_pages_only() {
        for target in [HOME_URL, APP_URL, "https://www.omni-x.co.in/settings/workspace",
                       "https://www.omni-x.co.in/github/issues", "https://www.omni-x.co.in/github/pulls"] {
            assert!(spark_workspace_page(&Url::parse(target).unwrap()), "{target}");
        }
        for target in [
            LOGIN_URL,
            "https://www.omni-x.co.in/logout",
            "https://www.omni-x.co.in/auth/callback",
            "https://www.omni-x.co.in/api/profile",
            "https://www.omni-x.co.in:8443/dashboard",
            "https://example.org/dashboard",
            "tauri://localhost/spark.html",
        ] {
            assert!(!spark_workspace_page(&Url::parse(target).unwrap()), "{target}");
        }
    }

    #[cfg(desktop)]
    #[test]
    fn spark_capabilities_separate_the_launcher_from_panel_commands() {
        use tauri::ipc::Origin;

        let mut context = app_context();
        let acl = context.runtime_authority_mut();
        let workspace = Origin::Remote { url: Url::parse(APP_URL).unwrap() };
        let external = Origin::Remote { url: Url::parse("https://example.org/").unwrap() };
        let local = Origin::Local;
        for command in ["spark_open", "spark_lock"] {
            assert!(acl.resolve_access(command, "main", "main", &workspace).is_some());
            assert!(acl.resolve_access(command, "main", "main", &local).is_none());
            assert!(acl.resolve_access(command, "main", "secondary", &workspace).is_none());
            assert!(acl.resolve_access(command, "spark", "spark", &local).is_none());
            assert!(acl.resolve_access(command, "main", "main", &external).is_none());
        }
        for command in ["spark_request", "spark_status", "spark_open_source"] {
            assert!(acl.resolve_access(command, "spark", "spark", &local).is_some());
            assert!(acl.resolve_access(command, "main", "main", &workspace).is_none());
            assert!(acl.resolve_access(command, "main", "main", &local).is_none());
            assert!(acl.resolve_access(command, "spark", "secondary", &local).is_none());
            assert!(acl.resolve_access(command, "spark", "spark", &workspace).is_none());
            assert!(acl.resolve_access(command, "spark", "spark", &external).is_none());
        }
    }

    #[test]
    fn control_routes_only_open_known_mobile_screens() {
        for action in [CONTROL_ACTION, CONTROL_INBOX_ACTION] {
            assert_eq!(control_action(&Url::parse(action).unwrap()), Some(action));
        }
        for target in [
            "https://example.com/.well-known/omnix-control/inbox",
            "https://www.omni-x.co.in/.well-known/omnix-control/inbox?device=unknown",
        ] {
            assert_eq!(control_action(&Url::parse(target).unwrap()), None);
        }
    }

    #[test]
    fn only_known_settings_actions_open_the_system_browser() {
        let action = Url::parse("https://www.omni-x.co.in/.well-known/omnix-web/settings/terms").unwrap();
        assert_eq!(website_destination(&action), Some("https://www.omni-x.co.in/settings/terms"));
        assert!(!can_navigate(&action));
        for target in [
            "https://example.com/.well-known/omnix-web/settings/terms",
            "https://www.omni-x.co.in/.well-known/omnix-web/settings/unknown",
            "https://www.omni-x.co.in/.well-known/omnix-web/settings?next=https://example.com",
        ] {
            assert_eq!(website_destination(&Url::parse(target).unwrap()), None);
        }
    }

    #[test]
    fn browser_action_matches_only_the_fixed_omnix_url() {
        assert!(is_browser_action(&Url::parse(BROWSER_ACTION).unwrap()));
        assert!(!can_navigate(&Url::parse(BROWSER_ACTION).unwrap()));
        for target in [
            "https://example.com/.well-known/omnix-open-browser",
            "https://www.omni-x.co.in/.well-known/omnix-open-browser?next=https://example.com",
        ] {
            assert!(!is_browser_action(&Url::parse(target).unwrap()));
        }
    }
}
