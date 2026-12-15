"""
OMNIRAG V7 Batch 2 — Notification Service Live Integration Verification
Target: http://localhost:18085 (Direct) & http://localhost:18080 (Gateway)
Database: notification_integration_db in omragul-integration-postgres

Verifies:
1. Public Health Check (/health)
2. Unauthenticated Access Rejection (401)
3. Internal Service Authentication & Legacy Header Compatibility
4. Ingestion Payload Validation (400)
5. Idempotent Ingestion & Deduplication
6. User-Level Data Isolation via RS256 JWT
7. Unread Count, Read Marking, Batch Read, and Notification Deletion
8. Direct PostgreSQL Schema, Rows, and Index Verification
"""

import json
import os
import subprocess
import time
import urllib.request
import urllib.error
import uuid
import jwt

NOTIFICATION_DIRECT_URL = "http://localhost:18085"
GATEWAY_URL = "http://localhost:18080"
PRIVATE_KEY_PATH = "secrets/private_key.pem"
INTERNAL_SECRET = "omragul-integration-test-secret-4096-phase2"

USER_A_ID = "33333333-3333-3333-3333-333333333333"
USER_B_ID = "44444444-4444-4444-4444-444444444444"


def run_psql(query: str) -> str:
    cmd = [
        "docker", "exec", "omragul-integration-postgres",
        "psql", "-U", "omragul_test_user", "-d", "notification_integration_db", "-t", "-A", "-c", query
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, check=True)
    return res.stdout.strip()


def mint_client_jwt(user_id: str, role: str = "ROLE_USER", username: str = "notif_verifier") -> str:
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
    print("OMNIRAG V7 NOTIFICATION SERVICE LIVE INTEGRATION VERIFICATION")
    print(f"Target: {NOTIFICATION_DIRECT_URL}")
    print("=" * 80)

    # -------------------------------------------------------------
    # STEP 0: CLEANUP TEST STATE
    # -------------------------------------------------------------
    print("\n[STEP 0] Resetting test state in notification_integration_db...")
    run_psql(f"DELETE FROM notifications WHERE recipient_id IN ('{USER_A_ID}', '{USER_B_ID}');")
    print("  -> PASS: Test notifications cleaned.")

    token_user_a = mint_client_jwt(USER_A_ID, "ROLE_USER", "user_a")
    token_user_b = mint_client_jwt(USER_B_ID, "ROLE_USER", "user_b")
    token_admin = mint_client_jwt(USER_A_ID, "ROLE_ADMIN", "admin")

    # -------------------------------------------------------------
    # STEP 1: PUBLIC HEALTH CHECK
    # -------------------------------------------------------------
    print("\n[STEP 1] Testing /health endpoint...")
    req = urllib.request.Request(f"{NOTIFICATION_DIRECT_URL}/health")
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 200, f"Expected 200, got {resp.status}"
        data = json.loads(resp.read().decode("utf-8"))
        assert data.get("status") == "UP", f"Expected UP, got {data}"
        assert data.get("service") == "notification-service", f"Expected notification-service, got {data}"
        print(f"  -> PASS: Health check 200 OK: {data}")

    # -------------------------------------------------------------
    # STEP 2: UNAUTHENTICATED ACCESS REJECTION
    # -------------------------------------------------------------
    print("\n[STEP 2] Testing unauthenticated access rejection on protected routes...")
    for endpoint in ["/api/notifications", "/api/notifications/unread-count", "/internal/notifications"]:
        try:
            req = urllib.request.Request(f"{NOTIFICATION_DIRECT_URL}{endpoint}")
            urllib.request.urlopen(req)
            assert False, f"Expected 401 for unauthenticated request to {endpoint}"
        except urllib.error.HTTPError as e:
            assert e.code == 401, f"Expected 401, got {e.code} for {endpoint}"
    print("  -> PASS: Protected routes strictly reject unauthenticated requests with HTTP 401.")

    # -------------------------------------------------------------
    # STEP 3: INTERNAL SERVICE AUTHENTICATION & HEADERS
    # -------------------------------------------------------------
    print("\n[STEP 3] Testing internal service authentication headers...")
    test_event_id = str(uuid.uuid4())
    sample_payload = {
        "recipient_id": USER_A_ID,
        "type": "DOCUMENT_PROCESSING",
        "title": "Auth Test Document Ready",
        "message": "Your document has been processed.",
        "source_service": "PROCESSING_SERVICE",
        "source_event_type": "DOCUMENT_PROCESSED",
        "source_event_id": test_event_id
    }

    # 3A: Missing secret
    try:
        req = urllib.request.Request(
            f"{NOTIFICATION_DIRECT_URL}/internal/notifications",
            data=json.dumps(sample_payload).encode("utf-8"),
            headers={"Content-Type": "application/json"},
            method="POST"
        )
        urllib.request.urlopen(req)
        assert False, "Should fail without secret"
    except urllib.error.HTTPError as e:
        assert e.code == 401, f"Expected 401, got {e.code}"
        print("  -> PASS: Missing secret rejected with HTTP 401")

    # 3B: Invalid secret
    try:
        req = urllib.request.Request(
            f"{NOTIFICATION_DIRECT_URL}/internal/notifications",
            data=json.dumps(sample_payload).encode("utf-8"),
            headers={"Content-Type": "application/json", "X-Internal-Service-Secret": "invalid-secret-xyz"},
            method="POST"
        )
        urllib.request.urlopen(req)
        assert False, "Should fail with invalid secret"
    except urllib.error.HTTPError as e:
        assert e.code == 401, f"Expected 401, got {e.code}"
        print("  -> PASS: Invalid secret rejected with HTTP 401")

    # 3C: Insecure default placeholder rejected
    try:
        req = urllib.request.Request(
            f"{NOTIFICATION_DIRECT_URL}/internal/notifications",
            data=json.dumps(sample_payload).encode("utf-8"),
            headers={"Content-Type": "application/json", "X-Internal-Service-Secret": "changeme"},
            method="POST"
        )
        urllib.request.urlopen(req)
        assert False, "Should fail with insecure default"
    except urllib.error.HTTPError as e:
        assert e.code == 401, f"Expected 401, got {e.code}"
        print("  -> PASS: Insecure default secret rejected with HTTP 401")

    # 3D: Valid X-Internal-Service-Secret
    req = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/internal/notifications",
        data=json.dumps(sample_payload).encode("utf-8"),
        headers={"Content-Type": "application/json", "X-Internal-Service-Secret": INTERNAL_SECRET},
        method="POST"
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 201, f"Expected 201, got {resp.status}"
        data = json.loads(resp.read().decode("utf-8"))
        assert data.get("title") == sample_payload["title"]
        notif_a1_id = data.get("id")
        print(f"  -> PASS: Valid internal request accepted with 201 Created (ID: {notif_a1_id})")

    # 3E: Legacy header X-Internal-Secret accepted
    sample_payload_2 = dict(sample_payload)
    sample_payload_2["source_event_id"] = str(uuid.uuid4())
    sample_payload_2["title"] = "Legacy Header Test"
    req = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/internal/notifications",
        data=json.dumps(sample_payload_2).encode("utf-8"),
        headers={"Content-Type": "application/json", "X-Internal-Secret": INTERNAL_SECRET},
        method="POST"
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 201, f"Expected 201, got {resp.status}"
        print("  -> PASS: Legacy X-Internal-Secret header accepted for backward compatibility (201)")

    # -------------------------------------------------------------
    # STEP 4: PAYLOAD VALIDATION
    # -------------------------------------------------------------
    print("\n[STEP 4] Testing event payload validation...")
    invalid_cases = [
        ("Missing recipient_id", {"type": "DOCUMENT_PROCESSING", "title": "T", "message": "M"}),
        ("Missing type", {"recipient_id": USER_A_ID, "title": "T", "message": "M"}),
        ("Missing title", {"recipient_id": USER_A_ID, "type": "DOCUMENT_PROCESSING", "message": "M"}),
        ("Blank message", {"recipient_id": USER_A_ID, "type": "DOCUMENT_PROCESSING", "title": "T", "message": "  "}),
    ]
    for desc, bad_payload in invalid_cases:
        try:
            req = urllib.request.Request(
                f"{NOTIFICATION_DIRECT_URL}/internal/notifications",
                data=json.dumps(bad_payload).encode("utf-8"),
                headers={"Content-Type": "application/json", "X-Internal-Service-Secret": INTERNAL_SECRET},
                method="POST"
            )
            urllib.request.urlopen(req)
            assert False, f"Expected 400 for {desc}"
        except urllib.error.HTTPError as e:
            assert e.code == 400, f"Expected 400 for {desc}, got {e.code}"
    print("  -> PASS: Malformed/missing payload fields rejected with HTTP 400 Bad Request.")

    # -------------------------------------------------------------
    # STEP 5: INGEST GENUINE MULTI-TENANT NOTIFICATIONS
    # -------------------------------------------------------------
    print("\n[STEP 5] Ingesting genuine notifications for User A and User B...")
    # Ingest for User B
    b_payload = {
        "recipient_id": USER_B_ID,
        "type": "SYSTEM",
        "title": "Welcome User B",
        "message": "System welcome notification for User B.",
        "source_service": "IDENTITY_SERVICE",
        "source_event_type": "USER_REGISTRATION",
        "source_event_id": str(uuid.uuid4())
    }
    req = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/internal/notifications",
        data=json.dumps(b_payload).encode("utf-8"),
        headers={"Content-Type": "application/json", "X-Internal-Service-Secret": INTERNAL_SECRET},
        method="POST"
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 201
        notif_b_id = json.loads(resp.read().decode("utf-8"))["id"]
        print(f"  -> PASS: Ingested notification for User B (ID: {notif_b_id})")

    # -------------------------------------------------------------
    # STEP 6: IDEMPOTENCY & DEDUPLICATION
    # -------------------------------------------------------------
    print("\n[STEP 6] Testing idempotency & duplicate event deduplication...")
    dedup_event_id = "dedup-test-event-001"
    dedup_payload = {
        "recipient_id": USER_A_ID,
        "type": "DOCUMENT_PROCESSING",
        "title": "Deduplication Document",
        "message": "Should be processed once.",
        "source_service": "PROCESSING_SERVICE",
        "source_event_type": "DOCUMENT_PROCESSED",
        "source_event_id": dedup_event_id
    }

    # First submission -> creates notification
    req1 = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/internal/notifications",
        data=json.dumps(dedup_payload).encode("utf-8"),
        headers={"Content-Type": "application/json", "X-Internal-Service-Secret": INTERNAL_SECRET},
        method="POST"
    )
    with urllib.request.urlopen(req1) as resp:
        assert resp.status == 201
        first_id = json.loads(resp.read().decode("utf-8"))["id"]

    # Second submission -> returns existing notification without creating new row
    req2 = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/internal/notifications",
        data=json.dumps(dedup_payload).encode("utf-8"),
        headers={"Content-Type": "application/json", "X-Internal-Service-Secret": INTERNAL_SECRET},
        method="POST"
    )
    with urllib.request.urlopen(req2) as resp:
        assert resp.status == 201
        second_id = json.loads(resp.read().decode("utf-8"))["id"]
        assert first_id == second_id, f"Idempotency failed: {first_id} != {second_id}"

    db_count = int(run_psql(f"SELECT count(*) FROM notifications WHERE source_service = 'PROCESSING_SERVICE' AND source_event_id = '{dedup_event_id}';"))
    assert db_count == 1, f"Expected 1 database row for idempotent event, found {db_count}"
    print(f"  -> PASS: Idempotency verified: re-submitting identical event returned existing ID {first_id} with exactly 1 DB record.")

    # -------------------------------------------------------------
    # STEP 7: USER-LEVEL DATA ISOLATION VIA JWT & INBOX OPERATIONS
    # -------------------------------------------------------------
    print("\n[STEP 7] Testing User-Level Data Isolation via RS256 JWT...")

    # 7A: User A queries their notifications
    req = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/api/notifications",
        headers={"Authorization": f"Bearer {token_user_a}"}
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 200
        page = json.loads(resp.read().decode("utf-8"))
        content = page["content"]
        assert len(content) >= 3, f"Expected at least 3 notifications for User A, got {len(content)}"
        for n in content:
            assert n["recipient_id"] == USER_A_ID, f"Leak: found notification for {n['recipient_id']} in User A feed!"
        print(f"  -> PASS: User A feed retrieved {len(content)} items with 100% recipient isolation.")

    # 7B: User A checks unread count
    req = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/api/notifications/unread-count",
        headers={"Authorization": f"Bearer {token_user_a}"}
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 200
        count_data = json.loads(resp.read().decode("utf-8"))
        unread_count_a = count_data["unread_count"]
        assert unread_count_a >= 3, f"Expected unread >= 3, got {unread_count_a}"
        print(f"  -> PASS: User A unread count = {unread_count_a}")

    # 7C: Cross-user access denial: User B cannot view User A's notification
    try:
        req = urllib.request.Request(
            f"{NOTIFICATION_DIRECT_URL}/api/notifications/{notif_a1_id}",
            headers={"Authorization": f"Bearer {token_user_b}"}
        )
        urllib.request.urlopen(req)
        assert False, "User B should not access User A's notification!"
    except urllib.error.HTTPError as e:
        assert e.code == 404, f"Expected 404 for cross-user notification lookup, got {e.code}"
        print("  -> PASS: Cross-user single notification access strictly denied (404 ResourceNotFound)")

    # 7D: Cross-user delete denial: User B cannot delete User A's notification
    try:
        req = urllib.request.Request(
            f"{NOTIFICATION_DIRECT_URL}/api/notifications/{notif_a1_id}",
            headers={"Authorization": f"Bearer {token_user_b}"},
            method="DELETE"
        )
        urllib.request.urlopen(req)
        assert False, "User B should not delete User A's notification!"
    except urllib.error.HTTPError as e:
        assert e.code == 404, f"Expected 404 for cross-user notification delete, got {e.code}"
        print("  -> PASS: Cross-user notification deletion strictly denied (404 ResourceNotFound)")

    # 7E: User A marks a single notification as read (idempotent)
    req = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/api/notifications/{notif_a1_id}/read",
        headers={"Authorization": f"Bearer {token_user_a}"},
        method="PATCH"
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 200
        data = json.loads(resp.read().decode("utf-8"))
        assert data["read"] is True, "Expected read to be true"
        assert data["read_at"] is not None, "Expected read_at timestamp"
        print(f"  -> PASS: Notification {notif_a1_id} marked as read.")

    # 7F: User A marks all as read
    req = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/api/notifications/read-all",
        headers={"Authorization": f"Bearer {token_user_a}"},
        method="PATCH"
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 200
        data = json.loads(resp.read().decode("utf-8"))
        assert data["updated_count"] >= 1, f"Expected updated >= 1, got {data['updated_count']}"
        print(f"  -> PASS: mark-all-as-read updated {data['updated_count']} notifications.")

    # 7G: User A verifies new unread count is 0
    req = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/api/notifications/unread-count",
        headers={"Authorization": f"Bearer {token_user_a}"}
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 200
        data = json.loads(resp.read().decode("utf-8"))
        assert data["unread_count"] == 0, f"Expected 0 unread, got {data['unread_count']}"
        print("  -> PASS: User A unread count is now exactly 0.")

    # 7H: User A deletes single notification
    req = urllib.request.Request(
        f"{NOTIFICATION_DIRECT_URL}/api/notifications/{notif_a1_id}",
        headers={"Authorization": f"Bearer {token_user_a}"},
        method="DELETE"
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 204, f"Expected 204 No Content, got {resp.status}"
        print(f"  -> PASS: Notification {notif_a1_id} deleted successfully (204 No Content).")

    # -------------------------------------------------------------
    # STEP 8: POSTGRESQL PERSISTENCE & SCHEMA VERIFICATION
    # -------------------------------------------------------------
    print("\n[STEP 8] Verifying PostgreSQL schema and records in notification_integration_db...")
    deleted_check = int(run_psql(f"SELECT count(*) FROM notifications WHERE id = '{notif_a1_id}';"))
    assert deleted_check == 0, "Deleted notification still exists in PostgreSQL!"

    user_b_count = int(run_psql(f"SELECT count(*) FROM notifications WHERE recipient_id = '{USER_B_ID}';"))
    assert user_b_count == 1, f"Expected 1 record for User B in DB, found {user_b_count}"

    index_check = run_psql("SELECT indexname FROM pg_indexes WHERE tablename = 'notifications' AND indexname = 'idx_notifications_source_idempotency';")
    assert "idx_notifications_source_idempotency" in index_check, "Partial unique idempotency index missing!"
    print("  -> PASS: Direct PostgreSQL assertions passed: records, deletes, and indexes verified.")

    # Cleanup test records
    run_psql(f"DELETE FROM notifications WHERE recipient_id IN ('{USER_A_ID}', '{USER_B_ID}');")
    print("\n" + "=" * 80)
    print("ALL NOTIFICATION SERVICE LIVE INTEGRATION TESTS PASSED SUCCESSFULLY!")
    print("=" * 80)


if __name__ == "__main__":
    main()
