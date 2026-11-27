# Google Maps Setup

All map pages (dashboard, trip history, replay, geofences, reports heatmap)
use the Google Maps JavaScript API. You need a browser API key.

## 1. Create the key

1. Open [Google Cloud Console](https://console.cloud.google.com/) →
   **APIs & Services → Library** → enable **Maps JavaScript API**.
2. **Credentials → Create Credentials → API key**.
3. Restrict the key (recommended):
   - **Application restrictions → HTTP referrers**: add your domain(s),
     e.g. `trackpulse.giggty.com/*` (and `192.168.1.80:8080/*` for LAN testing).
   - **API restrictions**: limit to **Maps JavaScript API**.
4. Enable billing on the project (required by Google even for low usage).

## 2. Paste it into TrackPulse

An admin opens **Settings → Maps** and pastes the key, then **Save changes**.
It is stored in the SQLite `settings` table (`google_maps_api_key`) and
served to browsers via `GET /api/settings/public` — this is by design
(browser keys are public; the HTTP-referrer restriction is what protects
them). **Never commit a real key to git** — keep it only in the database.

## 3. Verify

- Open `/map`. Without a key you see a setup hint linking to Settings.
- With a key the Google base map loads; markers, tracks, replay, geofence
  drawing, and the speeding heatmap all render on it.
- "Open map" links in reports point to Google Maps search URLs.

## Notes

- Map pages need internet access to `maps.googleapis.com` at runtime.
- Tracker ingestion (TCP 8082), storage, events, and reports work without a
  key — only the visual base map is affected.
- To rotate a leaked key: regenerate it in Google Cloud, paste the new one
  in Settings, save.
