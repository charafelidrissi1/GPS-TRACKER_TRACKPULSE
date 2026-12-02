mod protocol;
mod server;
mod storage;
mod api;
mod ws;
mod geo;
mod reports;
mod can_mqtt;

use std::sync::{Arc, Mutex};
use tokio::sync::broadcast;
use crate::server::listen_addr;
use crate::storage::{db_path, SqliteStorage};

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let database = db_path();
    let http_addr =
        std::env::var("GPS_TRACKER_HTTP_ADDR").unwrap_or_else(|_| "0.0.0.0:8080".to_string());
    let tcp_addr = listen_addr();
    let dashboard_addr = http_addr.replace("0.0.0.0", "localhost");

    println!("==============================================");
    println!("  GPS Tracker Fleet Platform (Rust)");
    println!("==============================================");
    println!("TCP tracker  : {}", tcp_addr);
    println!("HTTP API     : {}", http_addr);
    println!("WebSocket    : ws://{}/ws", dashboard_addr);
    println!("Dashboard    : http://{}/map", dashboard_addr);
    println!("First run    : open /setup to create the admin account");
    println!("Database     : {}", database);
    println!("Map tiles      : Google Maps (API key in Settings)");
    println!();

    // Shared SQLite storage (accessed by TCP server + HTTP API)
    let storage: Arc<Mutex<SqliteStorage>> =
        Arc::new(Mutex::new(SqliteStorage::open(&database)?));
    println!("SQLite storage opened");

    // Broadcast channel for live position/event streaming to WebSocket clients
    let (tx, _rx) = broadcast::channel::<ws::ServerMessage>(128);
    // Live tracker command registry (IMEI -> command sender) for GPRS commands.
    let commands: ws::CommandRegistry =
        Arc::new(Mutex::new(std::collections::HashMap::new()));
    let api_state = ws::AppState {
        storage: Arc::clone(&storage),
        tx: tx.clone(),
        commands: Arc::clone(&commands),
    };

    // Spawn the HTTP API server (port 8080) concurrently
    let api_handle = tokio::spawn(async move {
        if let Err(e) = api::start(api_state, &http_addr).await {
            eprintln!("HTTP API error: {}", e);
        }
    });

    // Pass the broadcast sender to the TCP server so it can notify clients
    // Server-side CAN bridge: read-only MQTT subscriber. Disabled when
    // GPS_TRACKER_MQTT_URL is unset (zero overhead, existing behavior).
    let can_cache = can_mqtt::CanCache::new();
    if can_mqtt::mqtt_url().is_some() {
        let cache = can_cache.clone();
        let storage_for_can = Arc::clone(&storage);
        tokio::spawn(async move {
            can_mqtt::run(cache, storage_for_can).await;
        });
        println!(
            "CAN bridge   : MQTT {} map {} max_age {}ms",
            can_mqtt::mqtt_url().unwrap_or_default(),
            std::env::var("GPS_TRACKER_CAN_MAP").unwrap_or_default(),
            can_mqtt::can_max_age_ms()
        );
    } else {
        println!("CAN bridge   : disabled (set GPS_TRACKER_MQTT_URL to enable)");
    }
    server::run(storage, tx, can_cache, commands).await?;

    // If TCP server returns, wait for API task too
    let _ = api_handle.await;
    Ok(())
}
