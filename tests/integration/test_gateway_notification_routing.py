"""
OMNIRAG V7 Batch 2 — Gateway Notification Routing Verification
Target: http://localhost:18080 (Gateway Service) -> http://notification-service-integration:8080

Verifies:
1. Unauthenticated requests to /api/notifications and /api/v1/notifications rejected by Gateway (401)
2. Authenticated GET /api/notifications routes correctly to Notification Service (200)
3. Authenticated GET /api/v1/notifications routes with prefix rewrite to Notification Service (200)
4. Authenticated GET /api/notifications/unread-count and /api/v1/notifications/unread-count route correctly (200)
5. Ingest notification for User A, verify retrieval via Gateway
6. User-level isolation enforced through Gateway: User B cannot view User A's notification (404)
7. PATCH /api/notifications/{id}/read via Gateway marks notification as read (200)
8. DELETE /api/notifications/{id} via Gateway removes notification (204)
"""

import json
import time
import urllib.request
import urllib.error
import uuid
import jwt

GATEWAY_URL = "http://localhost:18080"
NOTIFICATION_DIRECT_URL = "http://localhost:18085"
PRIVATE_KEY_PATH = "secrets/private_key.pem"
INTERNAL_SECRET = "omragul-integration-test-secret-4096-phase2"

USER_A_ID = "55555555-5555-5555-5555-555555555555"
USER_B_ID = "66666666-6666-6666-6666-666666666666"


def mint_client_jwt(user_id: str, role: str = "ROLE_USER", username: str = "gw_tester") -> str:
    with open(PRIVATE_KEY_PATH, "r", encoding="utf-8") as f:
        priv_key = f.read()
    now = int(time.time())
    payload = {
        "sub": user_id,
        "iss": "http://localhost:8080",
        "roles": [role],
        "email": f"{username}@omragul.local",
        "username": username,
        "iat": now,
        "exp": now + 3600
    }
    return jwt.encode(payload, priv_key, algorithm="RS256")


def main():
    print("=" * 80)
    print("OMNIRAG V7 GATEWAY NOTIFICATION ROUTING VERIFICATION")
    print(f"Gateway Target: {GATEWAY_URL}")
    print("=" * 80)

    token_user_a = mint_client_jwt(USER_A_ID, "ROLE_USER", "gw_user_a")
    token_user_b = mint_client_jwt(USER_B_ID, "ROLE_USER", "gw_user_b")

    # 1. Unauthenticated rejection through Gateway
    print("\n[1] Testing unauthenticated access through Gateway...")
    for path in ["/api/notifications", "/api/v1/notifications", "/api/notifications/unread-count"]:
        try:
            req = urllib.request.Request(f"{GATEWAY_URL}{path}")
            urllib.request.urlopen(req)
            assert False, f"Expected 401 for unauthenticated request to {path}"
        except urllib.error.HTTPError as e:
            assert e.code == 401, f"Expected 401, got {e.code} for {path}"
    print("  -> PASS: Gateway rejected unauthenticated requests with HTTP 401.")

    # 2. Authenticated GET /api/notifications through Gateway
    print("\n[2] Testing GET /api/notifications through Gateway...")
    req = urllib.request.Request(
        f"{GATEWAY_URL}/api/notifications",
        headers={"Authorization": f"Bearer {token_user_a}"}
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 200, f"Expected 200, got {resp.status}"
        data = json.loads(resp.read().decode("utf-8"))
        assert "content" in data, f"Expected PageResponseDto with 'content', got {data}"
        print(f"  -> PASS: GET /api/notifications routed successfully: 200 OK (totalElements: {data.get('total_elements')})")

    # 3. Authenticated GET /api/v1/notifications through Gateway (with prefix rewrite)
    print("\n[3] Testing GET /api/v1/notifications through Gateway (prefix rewrite)...")
    req = urllib.request.Request(
        f"{GATEWAY_URL}/api/v1/notifications",
        headers={"Authorization": f"Bearer {token_user_a}"}
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 200, f"Expected 200, got {resp.status}"
        data = json.loads(resp.read().decode("utf-8"))
        assert "content" in data, f"Expected PageResponseDto with 'content', got {data}"
        print(f"  -> PASS: GET /api/v1/notifications routed and rewritten successfully: 200 OK")

    # 4. Authenticated GET /api/notifications/unread-count and /api/v1/notifications/unread-count
    print("\n[4] Testing unread-count routes through Gateway...")
    for path in ["/api/notifications/unread-count", "/api/v1/notifications/unread-count"]:
        req = urllib.request.Request(
            f"{GATEWAY_URL}{path}",
            headers={"Authorization": f"Bearer {token_user_a}"}
        )
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 200, f"Expected 200, got {resp.status}"
            data = json.loads(resp.read().decode("utf-8"))
            assert "unread_count" in data, f"Expected unread_count in response, got {data}"
            print(f"  -> PASS: {path} returned unread_count: {data['unread_count']}")

    # 5. Ingest a notification for User A directly via internal endpoint, then verify retrieval via Gateway
    print("\n[5] Ingesting test notification for User A and retrieving via Gateway...")
    event_id = str(uuid.uuid4())
    sample_payload = {
        "recipient_id": USER_A_ID,
        "type": "DOCUMENT_PROCESSING",
        "title": "Gateway Test Notification",
        "message": "Testing delivery through gateway proxy.",
        "source_service": "PROCESSING_SERVICE",
        "source_event_type": "DOCUMENT_PROCESSED",
        "source_event_id": event_id
    }
    req_ingest = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/internal/notifications",
        data=json.dumps(sample_payload).encode("utf-8"),
        headers={"Content-Type": "application/json", "X-Internal-Service-Secret": INTERNAL_SECRET},
        method="POST"
    )
    with urllib.request.urlopen(req_ingest) as resp:
        assert resp.status == 201
        notif_id = json.loads(resp.read().decode("utf-8"))["id"]
        print(f"  -> Ingested notification {notif_id}")

    # Fetch through Gateway /api/notifications/{id}
    req_fetch = urllib.request.Request(
        f"{GATEWAY_URL}/api/notifications/{notif_id}",
        headers={"Authorization": f"Bearer {token_user_a}"}
    )
    with urllib.request.urlopen(req_fetch) as resp:
        assert resp.status == 200
        notif_data = json.loads(resp.read().decode("utf-8"))
        assert notif_data["id"] == notif_id
        assert notif_data["recipient_id"] == USER_A_ID
        assert notif_data["read"] is False
        print(f"  -> PASS: Retrieved notification {notif_id} via Gateway GET /api/notifications/{{id}}")

    # Fetch through Gateway /api/v1/notifications/{id}
    req_fetch_v1 = urllib.request.Request(
        f"{GATEWAY_URL}/api/v1/notifications/{notif_id}",
        headers={"Authorization": f"Bearer {token_user_a}"}
    )
    with urllib.request.urlopen(req_fetch_v1) as resp:
        assert resp.status == 200
        notif_data_v1 = json.loads(resp.read().decode("utf-8"))
        assert notif_data_v1["id"] == notif_id
        print(f"  -> PASS: Retrieved notification {notif_id} via Gateway GET /api/v1/notifications/{{id}}")

    # 6. User-level isolation through Gateway: User B cannot access User A's notification
    print("\n[6] Testing user-level isolation through Gateway...")
    try:
        req_cross = urllib.request.Request(
            f"{GATEWAY_URL}/api/notifications/{notif_id}",
            headers={"Authorization": f"Bearer {token_user_b}"}
        )
        urllib.request.urlopen(req_cross)
        assert False, "User B should not access User A's notification via Gateway"
    except urllib.error.HTTPError as e:
        assert e.code == 404, f"Expected 404 for cross-user access, got {e.code}"
        print("  -> PASS: Gateway correctly passed through 404 ResourceNotFound for cross-user access.")

    # 7. Mark as read via Gateway
    print("\n[7] Testing mark as read through Gateway (PATCH /api/notifications/{id}/read)...")
    req_read = urllib.request.Request(
        f"{GATEWAY_URL}/api/notifications/{notif_id}/read",
        headers={"Authorization": f"Bearer {token_user_a}"},
        method="PATCH"
    )
    with urllib.request.urlopen(req_read) as resp:
        assert resp.status == 200
        read_data = json.loads(resp.read().decode("utf-8"))
        assert read_data["read"] is True
        print(f"  -> PASS: Notification marked read via Gateway PATCH: {read_data['read_at']}")

    # 8. Delete through Gateway
    print("\n[8] Testing delete through Gateway (DELETE /api/notifications/{id})...")
    req_del = urllib.request.Request(
        f"{GATEWAY_URL}/api/notifications/{notif_id}",
        headers={"Authorization": f"Bearer {token_user_a}"},
        method="DELETE"
    )
    with urllib.request.urlopen(req_del) as resp:
        assert resp.status == 204
        print(f"  -> PASS: Notification deleted via Gateway DELETE (204 No Content)")

    # Verify 404 after deletion
    try:
        req_verify = urllib.request.Request(
            f"{GATEWAY_URL}/api/notifications/{notif_id}",
            headers={"Authorization": f"Bearer {token_user_a}"}
        )
        urllib.request.urlopen(req_verify)
        assert False, "Deleted notification should return 404"
    except urllib.error.HTTPError as e:
        assert e.code == 404
        print("  -> PASS: Verified notification is deleted (404 Not Found).")

    print("\n" + "=" * 80)
    print("ALL GATEWAY NOTIFICATION ROUTING TESTS PASSED SUCCESSFULLY!")
    print("=" * 80)


if __name__ == "__main__":
    main()
