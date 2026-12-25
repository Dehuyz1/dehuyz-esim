# Server API

Dehuyz eSIM can ask your own server for an activation code and install it. This page is for whoever writes that server.

In the app, open **Settings → eSIM server** and fill in the **Server address** (the full address of the endpoint) and the **API key**. After that, **Add eSIM** offers to get one from your server.

## Request

The app sends a request to exactly the address you entered. It adds nothing to the path.

```http
POST /api/esim HTTP/1.1
Host: example.com
Authorization: Bearer <API key>
Content-Type: application/json
Accept: application/json

{
  "request_id": "0b7c2c0e-6a55-4c0f-9a53-0f6c0d5b8d11",
  "selector": null,
  "app_version": "v1.0"
}
```

| Field | Meaning |
|---|---|
| `request_id` | Identifies the request. **Answer the same `request_id` with the same eSIM**, and never create a second order for it. |
| `selector` | `null` means any eSIM that is waiting. Otherwise free text, such as an order ID or a product name. What it means is up to you. |
| `app_version` | For your logs only. |

## Responses

### 200: the eSIM is ready

```json
{
  "activation_code": "LPA:1$smdp.example.com$ACTIVATION-CODE",
  "confirmation_code": null,
  "iccid": "8900000000000000001",
  "msisdn": "+10000000000",
  "order_id": "ORDER-123"
}
```

| Field | Required | Meaning |
|---|---|---|
| `activation_code` | yes | In the form `LPA:1$server$code` |
| `confirmation_code` | no | Only if the carrier asks for one |
| `iccid` | no, but recommended | Lets the app refuse an eSIM that is already on the card **before** the code is used up |
| `msisdn` | no | Phone number, saved in the details of the eSIM |
| `order_id` | no | Order ID, saved in the details of the eSIM |

The provider's name is not needed. The app reads it from the eSIM.

### 202: still being prepared

The body is ignored. The app sends the same request again after `Retry-After` seconds (2 to 30, 5 if missing), for up to 2 minutes. If the user tries again later, `request_id` is still the same.

### Errors

| Status | What the app does |
|---|---|
| 401, 403 | Says that the API key was refused |
| Any other status | Shows `message` (or `error`) from the JSON body |
| 200 without a valid `activation_code` | Says that the answer had no valid activation code |

```json
{ "message": "No eSIM is waiting" }
```

## When `request_id` changes

The app keeps one `request_id` per `selector` until the matter is settled, so that a lost connection does not cost you a second eSIM.

- **New** after the eSIM was installed, after the carrier refused the code, after a 3xx or 4xx answer other than 401 and 403, or if the eSIM turns out to be on the card already.
- **Unchanged** after 202, 401, 403, 5xx, an unreachable server, an invalid answer, or a download that was interrupted by the network or the card.

## Security

- HTTPS is required. The only exceptions are `http://localhost` and `http://127.0.0.1`, for testing on the phone itself.
- Redirects are not followed, so that the API key is not sent anywhere else. Enter the final address.
- Answers may be up to 64 KB.
- Don't mark an order as done just because you sent the code. The app does not report back after installing.

## Test server

Python 3, no dependencies. It answers 202 once, then 200.

```python
import json
from http.server import BaseHTTPRequestHandler, HTTPServer

KEY, seen = "change-me", set()

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.headers.get("Authorization") != f"Bearer {KEY}":
            return self.reply(401, {"message": "Wrong API key"})
        if body["request_id"] not in seen:
            seen.add(body["request_id"])
            return self.reply(202, {}, {"Retry-After": "2"})
        self.reply(200, {"activation_code": "LPA:1$smdp.example.com$CODE", "order_id": "ORDER-123"})

    def reply(self, status, data, headers={}):
        raw = json.dumps(data).encode()
        self.send_response(status)
        for k, v in {"Content-Type": "application/json", "Content-Length": str(len(raw)), **headers}.items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(raw)

HTTPServer(("127.0.0.1", 8765), Handler).serve_forever()
```

To reach it from a phone over USB, run `adb reverse tcp:8765 tcp:8765` and enter `http://127.0.0.1:8765/`.
