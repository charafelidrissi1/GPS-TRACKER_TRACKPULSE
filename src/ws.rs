//! WebSocket module for live position + event streaming (Phase 5).
//!
//! The TCP tracker server broadcasts every received position and generated
//! event on a `tokio::sync::broadcast` channel. Dashboard clients connect
//! via WebSocket to `/ws`, subscribe to that channel, and receive real-time
//! JSON messages.

use axum::{
    extract::{ws::{Message, WebSocket, WebSocketUpgrade}, State},
    response::Response,
    Extension,
};
use serde_json::{json, Value};
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::broadcast;

use crate::api::auth::CurrentUser;
use crate::storage::{Position, SqliteStorage};

/// A GPRS command waiting to be written to a live tracker socket.
/// The TCP connection task writes the Codec 12 packet and completes
/// `responder` when the `0x06` reply arrives (or drops it on disconnect).
pub struct PendingCommand {
    pub command: String,
    pub responder: tokio::sync::oneshot::Sender<Result<String, String>>,
}

/// Live tracker sockets by IMEI. The TCP server inserts on login and removes
/// on disconnect; the HTTP API looks up entries to send Codec 12 commands.
pub type CommandRegistry = Arc<
    std::sync::Mutex<
        std::collections::HashMap<String, tokio::sync::mpsc::UnboundedSender<PendingCommand>>,
    >,
>;

/// Message broadcast from the server to all dashboard WebSocket clients.
#[derive(Clone, Debug)]
pub enum ServerMessage {
    Position(Position),
    Event { imei: String, payload: String }, // payload is pre-serialized JSON
}

/// Shared application state.
#[derive(Clone)]
pub struct AppState {
    pub storage: Arc<std::sync::Mutex<SqliteStorage>>,
    pub tx: broadcast::Sender<ServerMessage>,
    pub commands: CommandRegistry,
}

/// Handle an incoming WebSocket upgrade request.
pub async fn ws_handler(
    ws: WebSocketUpgrade,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let rx = state.tx.subscribe();
    ws.on_upgrade(move |socket| handle_socket(socket, rx, user, state.storage))
}

/// Per-connection WebSocket loop: subscribe to broadcast, forward to client.
/// Viewers only receive positions/events for their assigned devices.
async fn handle_socket(
    mut socket: WebSocket,
    mut rx: broadcast::Receiver<ServerMessage>,
    user: CurrentUser,
    storage: Arc<std::sync::Mutex<SqliteStorage>>,
) {
    // Send an initial hello so the client knows the connection is open.
    let _ = socket.send(Message::Text(json!({
        "type": "hello",
        "message": "connected to GPS tracker"
    }).to_string().into())).await;

    // Viewers get a cached assignment set, refreshed every minute so admin
    // assignment changes apply without reconnecting.
    let mut allowed: Option<std::collections::HashSet<String>> = None;
    let mut refresh = tokio::time::interval(Duration::from_secs(60));

    let visible = |imei: &str, allowed: &Option<std::collections::HashSet<String>>| -> bool {
        if user.is_admin() {
            return true;
        }
        allowed.as_ref().map(|set| set.contains(imei)).unwrap_or(false)
    };

    if !user.is_admin() {
        allowed = storage.lock().ok().map(|guard| {
            guard
                .get_user_device_imeis(user.id)
                .unwrap_or_default()
                .into_iter()
                .collect()
        });
    }

    loop {
        tokio::select! {
            _ = refresh.tick() => {
                if !user.is_admin() {
                    if let Ok(guard) = storage.lock() {
                        allowed = Some(guard.get_user_device_imeis(user.id).unwrap_or_default().into_iter().collect());
                    }
                }
            }
            // Incoming message from broadcast channel -> send to WebSocket client
            msg = rx.recv() => {
                match msg {
                    Ok(ServerMessage::Position(pos)) => {
                        if !visible(&pos.imei, &allowed) {
                            continue;
                        }
                        let payload = json!({
                            "type": "position",
                            "data": pos
                        });
                        if socket.send(Message::Text(payload.to_string().into())).await.is_err() {
                            break;
                        }
                    }
                    Ok(ServerMessage::Event { imei, payload }) => {
                        if !visible(&imei, &allowed) {
                            continue;
                        }
                        let value: Value = serde_json::from_str(&payload).unwrap_or(json!({"type":"event","message":payload}));
                        if socket.send(Message::Text(value.to_string().into())).await.is_err() {
                            break;
                        }
                    }
                    Err(broadcast::error::RecvError::Lagged(n)) => {
                        eprintln!("[ws] lagged behind {} messages", n);
                        // Resubscribe; we may have missed messages but keep going.
                    }
                    Err(broadcast::error::RecvError::Closed) => break,
                }
            }
            // Incoming WebSocket message from client -> we ignore (client is read-only for now)
            Some(Ok(msg)) = socket.recv() => {
                match msg {
                    Message::Close(_) => break,
                    Message::Ping(_) | Message::Pong(_) | Message::Text(_) | Message::Binary(_) => {}
                }
            }
            else => break,
        }
    }
}
