use axum::{
    extract::State,
    http::{HeaderMap, StatusCode},
    routing::{get, post},
    Json, Router,
};
use melocap_core::{core_info, ping, CoreInfo, PROTOCOL_VERSION};
use serde::{Deserialize, Serialize};
use std::{
    env, fs,
    io::{self, Write},
    path::{Path, PathBuf},
    process,
    sync::Arc,
};
use tokio::{net::TcpListener, sync::Notify};

const TOKEN_HEADER: &str = "x-melocap-token";

#[derive(Clone)]
struct AppState {
    token: Option<String>,
    shutdown: Arc<Notify>,
    pid: u32,
}

#[derive(Debug, Clone)]
struct CliArgs {
    port: u16,
    token: Option<String>,
    state_file: Option<PathBuf>,
}

#[derive(Serialize)]
struct ReadyEvent {
    event: &'static str,
    host: &'static str,
    port: u16,
    pid: u32,
    version: &'static str,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct StateFilePayload {
    port: u16,
    pid: u32,
    version: &'static str,
    protocol_version: u32,
}

#[derive(Serialize)]
struct HealthResponse {
    status: &'static str,
    pid: u32,
    version: &'static str,
}

#[derive(Deserialize)]
struct PingRequest {
    #[serde(default)]
    message: String,
}

#[derive(Serialize)]
struct PingResponse {
    reply: String,
}

#[derive(Serialize)]
struct ShutdownResponse {
    status: &'static str,
}

#[derive(Serialize)]
struct ErrorResponse {
    error: &'static str,
}

fn parse_args() -> Result<CliArgs, String> {
    let mut port: u16 = 0;
    let mut token: Option<String> = None;
    let mut state_file: Option<PathBuf> = None;

    let mut args = env::args().skip(1);
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--port" => {
                let value = args
                    .next()
                    .ok_or_else(|| "--port requires a value".to_string())?;
                port = value
                    .parse::<u16>()
                    .map_err(|_| format!("invalid --port value: {value}"))?;
            }
            "--token" => {
                let value = args
                    .next()
                    .ok_or_else(|| "--token requires a value".to_string())?;
                if !value.is_empty() {
                    token = Some(value);
                }
            }
            "--state-file" => {
                let value = args
                    .next()
                    .ok_or_else(|| "--state-file requires a value".to_string())?;
                state_file = Some(PathBuf::from(value));
            }
            "-h" | "--help" => {
                println!(
                    "Usage: melocap-core [--port <u16>] [--token <string>] [--state-file <path>]"
                );
                process::exit(0);
            }
            other => {
                return Err(format!("unknown argument: {other}"));
            }
        }
    }

    Ok(CliArgs {
        port,
        token,
        state_file,
    })
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

fn is_authorized(state: &AppState, headers: &HeaderMap) -> bool {
    let Some(expected) = state.token.as_deref() else {
        return true;
    };
    let Some(provided) = headers.get(TOKEN_HEADER).and_then(|v| v.to_str().ok()) else {
        return false;
    };
    constant_time_eq(expected.as_bytes(), provided.as_bytes())
}

fn unauthorized() -> (StatusCode, Json<ErrorResponse>) {
    (
        StatusCode::UNAUTHORIZED,
        Json(ErrorResponse {
            error: "unauthorized",
        }),
    )
}

async fn health(State(state): State<AppState>) -> Json<HealthResponse> {
    Json(HealthResponse {
        status: "ok",
        pid: state.pid,
        version: env!("CARGO_PKG_VERSION"),
    })
}

async fn info(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<CoreInfo>, (StatusCode, Json<ErrorResponse>)> {
    if !is_authorized(&state, &headers) {
        return Err(unauthorized());
    }
    Ok(Json(core_info()))
}

async fn ping_get(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<PingResponse>, (StatusCode, Json<ErrorResponse>)> {
    if !is_authorized(&state, &headers) {
        return Err(unauthorized());
    }
    Ok(Json(PingResponse { reply: ping("") }))
}

async fn ping_post(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<PingRequest>,
) -> Result<Json<PingResponse>, (StatusCode, Json<ErrorResponse>)> {
    if !is_authorized(&state, &headers) {
        return Err(unauthorized());
    }
    Ok(Json(PingResponse {
        reply: ping(&req.message),
    }))
}

async fn shutdown_handler(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<ShutdownResponse>, (StatusCode, Json<ErrorResponse>)> {
    if !is_authorized(&state, &headers) {
        return Err(unauthorized());
    }
    state.shutdown.notify_waiters();
    Ok(Json(ShutdownResponse {
        status: "shutting_down",
    }))
}

fn build_router(state: AppState) -> Router {
    Router::new()
        .route("/health", get(health))
        .route("/v1/info", get(info))
        .route("/v1/ping", get(ping_get).post(ping_post))
        .route("/v1/shutdown", post(shutdown_handler))
        .with_state(state)
}

fn write_state_file(path: &Path, payload: &StateFilePayload) -> io::Result<()> {
    if let Some(parent) = path.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }
    let mut tmp_name = path
        .file_name()
        .map(|n| n.to_os_string())
        .unwrap_or_default();
    tmp_name.push(".tmp");
    let tmp_path = path.with_file_name(tmp_name);
    let data = serde_json::to_vec(payload)
        .map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
    {
        let mut f = fs::File::create(&tmp_path)?;
        f.write_all(&data)?;
        f.sync_all()?;
    }
    if path.exists() {
        let _ = fs::remove_file(path);
    }
    fs::rename(&tmp_path, path)?;
    Ok(())
}

fn remove_state_file(path: &Path) {
    if let Err(err) = fs::remove_file(path) {
        if err.kind() != io::ErrorKind::NotFound {
            eprintln!("failed to remove state file {}: {err}", path.display());
        }
    }
}

#[tokio::main]
async fn main() {
    let args = match parse_args() {
        Ok(args) => args,
        Err(err) => {
            eprintln!("argument error: {err}");
            process::exit(2);
        }
    };

    let listener = match TcpListener::bind(("127.0.0.1", args.port)).await {
        Ok(l) => l,
        Err(err) => {
            eprintln!("failed to bind 127.0.0.1:{}: {err}", args.port);
            process::exit(1);
        }
    };

    let bound_port = listener.local_addr().expect("local addr").port();
    let pid = process::id();

    if let Some(state_file) = args.state_file.as_deref() {
        let payload = StateFilePayload {
            port: bound_port,
            pid,
            version: env!("CARGO_PKG_VERSION"),
            protocol_version: PROTOCOL_VERSION,
        };
        if let Err(err) = write_state_file(state_file, &payload) {
            eprintln!(
                "failed to write state file {}: {err}",
                state_file.display()
            );
            process::exit(1);
        }
    }

    let shutdown = Arc::new(Notify::new());
    let state = AppState {
        token: args.token,
        shutdown: Arc::clone(&shutdown),
        pid,
    };

    let ready = ReadyEvent {
        event: "ready",
        host: "127.0.0.1",
        port: bound_port,
        pid,
        version: env!("CARGO_PKG_VERSION"),
    };
    let line = serde_json::to_string(&ready).expect("serialize ready event");
    let mut stdout = io::stdout().lock();
    let _ = writeln!(stdout, "{line}");
    let _ = stdout.flush();
    drop(stdout);

    let router = build_router(state);
    let signal_shutdown = Arc::clone(&shutdown);
    tokio::spawn(async move {
        if tokio::signal::ctrl_c().await.is_ok() {
            signal_shutdown.notify_waiters();
        }
    });

    let serve_result = axum::serve(listener, router)
        .with_graceful_shutdown(async move {
            shutdown.notified().await;
        })
        .await;

    if let Some(state_file) = args.state_file.as_deref() {
        remove_state_file(state_file);
    }

    if let Err(err) = serve_result {
        eprintln!("server error: {err}");
        process::exit(1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::{
        io::{AsyncReadExt, AsyncWriteExt},
        net::TcpStream,
    };

    async fn send_raw_http(port: u16, req: &str) -> String {
        let mut stream = TcpStream::connect(("127.0.0.1", port))
            .await
            .expect("connect test server");
        stream.write_all(req.as_bytes()).await.expect("write req");
        stream.flush().await.expect("flush req");
        let mut buf = Vec::new();
        stream.read_to_end(&mut buf).await.expect("read resp");
        String::from_utf8_lossy(&buf).into_owned()
    }

    #[tokio::test]
    async fn daemon_routes_enforce_token_and_shutdown_gracefully() {
        let listener = TcpListener::bind(("127.0.0.1", 0))
            .await
            .expect("bind ephemeral port");
        let port = listener.local_addr().unwrap().port();
        let shutdown = Arc::new(Notify::new());
        let state = AppState {
            token: Some("secret-123".to_string()),
            shutdown: Arc::clone(&shutdown),
            pid: 4242,
        };

        let server = tokio::spawn(async move {
            axum::serve(listener, build_router(state))
                .with_graceful_shutdown(async move {
                    shutdown.notified().await;
                })
                .await
                .expect("serve");
        });

        let health_resp = send_raw_http(
            port,
            "GET /health HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n",
        )
        .await;
        assert!(
            health_resp.starts_with("HTTP/1.1 200"),
            "unexpected health response: {health_resp:?}"
        );
        assert!(health_resp.contains("\"status\":\"ok\""));

        let unauth_resp = send_raw_http(
            port,
            "GET /v1/info HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n",
        )
        .await;
        assert!(
            unauth_resp.starts_with("HTTP/1.1 401"),
            "unexpected unauth response: {unauth_resp:?}"
        );

        let wrong_token_resp = send_raw_http(
            port,
            "GET /v1/info HTTP/1.1\r\nHost: 127.0.0.1\r\nX-MeloCap-Token: wrong\r\nConnection: close\r\n\r\n",
        )
        .await;
        assert!(
            wrong_token_resp.starts_with("HTTP/1.1 401"),
            "unexpected wrong_token response: {wrong_token_resp:?}"
        );

        let info_resp = send_raw_http(
            port,
            "GET /v1/info HTTP/1.1\r\nHost: 127.0.0.1\r\nX-MeloCap-Token: secret-123\r\nConnection: close\r\n\r\n",
        )
        .await;
        assert!(
            info_resp.starts_with("HTTP/1.1 200"),
            "unexpected info response: {info_resp:?}"
        );
        assert!(info_resp.contains("\"engine_name\":\"melocap-core\""));

        let body = r#"{"message":"hi"}"#;
        let ping_req = format!(
            "POST /v1/ping HTTP/1.1\r\nHost: 127.0.0.1\r\nX-MeloCap-Token: secret-123\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
            body.len(),
            body
        );
        let ping_resp = send_raw_http(port, &ping_req).await;
        assert!(
            ping_resp.starts_with("HTTP/1.1 200"),
            "unexpected ping response: {ping_resp:?}"
        );
        assert!(ping_resp.contains("\"reply\":\"pong:hi\""));

        let shutdown_resp = send_raw_http(
            port,
            "POST /v1/shutdown HTTP/1.1\r\nHost: 127.0.0.1\r\nX-MeloCap-Token: secret-123\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
        )
        .await;
        assert!(
            shutdown_resp.starts_with("HTTP/1.1 200"),
            "unexpected shutdown response: {shutdown_resp:?}"
        );
        assert!(shutdown_resp.contains("\"status\":\"shutting_down\""));

        tokio::time::timeout(std::time::Duration::from_secs(3), server)
            .await
            .expect("server shuts down within timeout")
            .expect("server join ok");
    }
}
