//! Vehicle expense tracker API.
//!
//! Endpoints (all require auth + device visibility):
//!   GET    /api/devices/{imei}/expenses       — list (newest first, `?limit=`)
//!   POST   /api/devices/{imei}/expenses       — create {category_group, category, amount, currency?, note?, timestamp_ms?}
//!   DELETE /api/devices/{imei}/expenses/{id}  — delete one entry

use axum::{
    extract::{Path, Query, State},
    http::StatusCode,
    response::{IntoResponse, Json, Response},
    Extension,
};
use serde::{Deserialize, Serialize};

use crate::api::{auth::CurrentUser, device_visible};
use crate::ws::AppState;

#[derive(Serialize)]
pub struct ExpenseList {
    pub expenses: Vec<crate::storage::Expense>,
    pub total: f64,
    pub currency: String,
}

#[derive(Deserialize)]
pub struct ExpenseQuery {
    #[serde(default = "default_limit")]
    pub limit: usize,
}

fn default_limit() -> usize {
    500
}

#[derive(Deserialize)]
pub struct CreateExpenseBody {
    #[serde(default)]
    pub category_group: Option<String>,
    #[serde(default)]
    pub category: Option<String>,
    pub amount: f64,
    #[serde(default)]
    pub currency: Option<String>,
    #[serde(default)]
    pub note: Option<String>,
    #[serde(default)]
    pub timestamp_ms: Option<u64>,
}

fn error(status: StatusCode, message: &str) -> Response {
    (
        status,
        Json(serde_json::json!({ "error": message })),
    )
        .into_response()
}

pub async fn list_expenses(
    Path(imei): Path<String>,
    Query(q): Query<ExpenseQuery>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let storage = state.storage.lock().unwrap();
    if !device_visible(&storage, &user, &imei) {
        return (
            StatusCode::FORBIDDEN,
            Json(serde_json::json!({ "error": "no access to this device" })),
        )
            .into_response();
    }
    let limit = q.limit.clamp(1, 5000);
    let expenses = storage.list_expenses(&imei, limit).unwrap_or_default();
    let total: f64 = expenses.iter().map(|e| e.amount).sum();
    let currency = expenses
        .first()
        .map(|e| e.currency.clone())
        .unwrap_or_else(|| "MAD".to_string());
    Json(ExpenseList {
        expenses,
        total,
        currency,
    })
    .into_response()
}

pub async fn create_expense(
    Path(imei): Path<String>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
    Json(body): Json<CreateExpenseBody>,
) -> Response {
    let storage = state.storage.lock().unwrap();
    if !device_visible(&storage, &user, &imei) {
        return (
            StatusCode::FORBIDDEN,
            Json(serde_json::json!({ "error": "no access to this device" })),
        )
            .into_response();
    }
    if !body.amount.is_finite() || body.amount < 0.0 || body.amount > 100_000_000.0 {
        return error(StatusCode::BAD_REQUEST, "amount must be 0..=1e8");
    }
    let group = body.category_group.as_deref().unwrap_or("unavoidable");
    let category = body.category.as_deref().unwrap_or("Fuel");
    let currency = body.currency.as_deref().unwrap_or("MAD");
    let ts = body.timestamp_ms.unwrap_or_else(|| {
        chrono::Utc::now().timestamp_millis() as u64
    });
    // Validate category against known list (normalizer falls back to Fuel).
    let cat = crate::storage::normalize_expense_category(category);
    // Reject unknown groups explicitly? Normalizer maps to unavoidable;
    // accept both spellings case-insensitively.
    let gl = group.trim().to_lowercase();
    if gl != "unavoidable" && gl != "avoidable" {
        return error(StatusCode::BAD_REQUEST, "category_group must be unavoidable|avoidable");
    }
    drop(storage);
    let storage = state.storage.lock().unwrap();
    match storage.create_expense(
        &imei,
        &gl,
        &cat,
        body.amount,
        currency,
        body.note.as_deref(),
        ts,
    ) {
        Ok(id) => {
            let exp = storage.get_expense(id).ok().flatten();
            match exp {
                Some(e) => Json(serde_json::json!({ "ok": true, "expense": e })).into_response(),
                None => error(
                    StatusCode::INTERNAL_SERVER_ERROR,
                    "could not load the new expense",
                ),
            }
        }
        Err(_) => error(
            StatusCode::INTERNAL_SERVER_ERROR,
            "could not save expense",
        ),
    }
}

pub async fn delete_expense(
    Path((imei, id)): Path<(String, i64)>,
    State(state): State<AppState>,
    Extension(user): Extension<CurrentUser>,
) -> Response {
    let storage = state.storage.lock().unwrap();
    if !device_visible(&storage, &user, &imei) {
        return (
            StatusCode::FORBIDDEN,
            Json(serde_json::json!({ "error": "no access to this device" })),
        )
            .into_response();
    }
    // Ensure the row belongs to this device before deleting.
    match storage.get_expense(id).unwrap_or(None) {
        Some(e) if e.imei == imei => match storage.delete_expense(id) {
            Ok(true) => Json(serde_json::json!({ "ok": true })).into_response(),
            _ => error(StatusCode::NOT_FOUND, "expense not found"),
        },
        _ => error(StatusCode::NOT_FOUND, "expense not found"),
    }
}
