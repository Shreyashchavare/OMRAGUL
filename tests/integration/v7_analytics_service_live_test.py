#!/usr/bin/env python3
"""
OMNIRAG V7 Analytics Service Live Integration Verification Test.

Validates the live Docker container 'omragul-integration-analytics-service' running in the
Docker Compose integration network against PostgreSQL 'omragul-integration-postgres'.

Covers:
1. Health endpoint (/health)
2. Security & Internal Service Authentication (valid, invalid, default secrets)
3. Event ingestion validation (valid vs invalid payloads)
4. Idempotency & duplicate event handling (producer UUID deduplication)
5. Event persistence in PostgreSQL (analytics_integration_db)
6. User-level data isolation (User A vs User B vs Admin)
7. Global system dashboard RBAC (/api/analytics/dashboard)
8. Direct database indexing and schema validation
"""

import datetime
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
import jwt

ANALYTICS_DIRECT_URL = "http://localhost:18084"
PRIVATE_KEY_PATH = "secrets/private_key.pem"
INTERNAL_SERVICE_SECRET = "omragul-integration-test-secret-4096-phase2"

USER_A_ID = "11111111-aaaa-4aaa-aaaa-111111111111"
USER_B_ID = "22222222-bbbb-4bbb-bbbb-222222222222"
ADMIN_USER_ID = "99999999-ffff-4fff-ffff-999999999999"


def run_psql(query: str) -> str:
    """Executes a SQL query in the integration postgres container."""
    cmd = [
        "docker", "exec", "omragul-integration-postgres",
        "psql", "-U", "omragul_test_user", "-d", "analytics_integration_db", "-t", "-A", "-c", query
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, check=True)
    return res.stdout.strip()


def mint_jwt(user_id: str, username: str, roles: list) -> str:
    """Mints an RS256 JWT using the project's test private key."""
    with open(PRIVATE_KEY_PATH, "r", encoding="utf-8") as f:
        priv_key = f.read()
    now = int(time.time())
    payload = {
        "sub": user_id,
        "iss": "http://localhost:8080",
        "roles": roles,
        "email": f"{username}@omragul.local",
        "username": username,
        "iat": now,
        "exp": now + 3600
    }
    return jwt.encode(payload, priv_key, algorithm="RS256")


def http_request(url: str, method: str = "GET", headers: dict = None, body: dict = None):
    """Executes HTTP request and returns (status_code, response_dict_or_str)."""
    headers = headers or {}
    data = None
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        headers["Content-Type"] = "application/json"

    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            status = resp.status
            content = resp.read().decode("utf-8")
            try:
                return status, json.loads(content)
            except Exception:
                return status, content
    except urllib.error.HTTPError as e:
        content = e.read().decode("utf-8")
        try:
            return e.code, json.loads(content)
        except Exception:
            return e.code, content


def main():
    print("=" * 80)
    print("OMNIRAG V7 ANALYTICS SERVICE LIVE INTEGRATION VERIFICATION")
    print(f"Target: {ANALYTICS_DIRECT_URL}")
    print("=" * 80)

    # 0. Clean test state in analytics_integration_db
    print("\n[STEP 0] Resetting analytics_events test state...")
    run_psql("DELETE FROM analytics_events;")
    print("  -> PASS: Database table cleaned for deterministic run.")

    # 1. Health Endpoint Verification
    print("\n[STEP 1] Testing /health endpoint...")
    status, body = http_request(f"{ANALYTICS_DIRECT_URL}/health")
    assert status == 200, f"Expected 200, got {status}: {body}"
    assert body.get("status") == "UP", f"Expected status UP, got: {body}"
    assert body.get("service") == "analytics-service", f"Expected service analytics-service, got: {body}"
    print(f"  -> PASS: Health check 200 OK: {body}")

    # 2. Unauthenticated Protected Access
    print("\n[STEP 2] Testing unauthenticated access rejection on protected routes...")
    status, body = http_request(f"{ANALYTICS_DIRECT_URL}/api/analytics/dashboard")
    assert status in (401, 403), f"Expected 401/403 for unauthenticated access, got {status}: {body}"
    print(f"  -> PASS: Unauthenticated access rejected with HTTP {status}")

    # 3. Internal Secret Authentication
    print("\n[STEP 3] Testing internal service authentication headers...")
    now_iso = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    test_event_template = {
        "event_id": str(uuid.uuid4()),
        "event_type": "DOCUMENT_UPLOADED",
        "source_service": "KNOWLEDGE_SERVICE",
        "occurred_at": now_iso,
        "actor_id": USER_A_ID,
        "status": "SUCCESS",
        "resource_id": str(uuid.uuid4()),
        "duration_ms": 120
    }

    # 3a. Missing Secret
    status, body = http_request(
        f"{ANALYTICS_DIRECT_URL}/internal/analytics/events",
        method="POST",
        body=test_event_template
    )
    assert status in (401, 403), f"Expected 401/403 for missing internal secret, got {status}: {body}"
    print(f"  -> PASS: Missing secret rejected with HTTP {status}")

    # 3b. Invalid Secret
    status, body = http_request(
        f"{ANALYTICS_DIRECT_URL}/internal/analytics/events",
        method="POST",
        headers={"X-Internal-Service-Secret": "invalid-bogus-secret-key"},
        body=test_event_template
    )
    assert status in (401, 403), f"Expected 401/403 for invalid secret, got {status}: {body}"
    print(f"  -> PASS: Invalid secret rejected with HTTP {status}")

    # 3c. Insecure Default Secret
    status, body = http_request(
        f"{ANALYTICS_DIRECT_URL}/internal/analytics/events",
        method="POST",
        headers={"X-Internal-Service-Secret": "change-me-internal-secret"},
        body=test_event_template
    )
    assert status in (401, 403), f"Expected 401/403 for insecure default secret, got {status}: {body}"
    print(f"  -> PASS: Insecure default secret rejected with HTTP {status}")

    # 4. Payload Validation
    print("\n[STEP 4] Testing event payload validation...")
    # Missing event_id
    bad_payload = dict(test_event_template)
    del bad_payload["event_id"]
    status, body = http_request(
        f"{ANALYTICS_DIRECT_URL}/internal/analytics/events",
        method="POST",
        headers={"X-Internal-Service-Secret": INTERNAL_SERVICE_SECRET},
        body=bad_payload
    )
    assert status == 400, f"Expected 400 for missing event_id, got {status}: {body}"

    # Invalid event_type enum value
    bad_payload = dict(test_event_template)
    bad_payload["event_type"] = "INVALID_EVENT_TYPE_123"
    status, body = http_request(
        f"{ANALYTICS_DIRECT_URL}/internal/analytics/events",
        method="POST",
        headers={"X-Internal-Service-Secret": INTERNAL_SERVICE_SECRET},
        body=bad_payload
    )
    assert status == 400, f"Expected 400 for invalid event_type, got {status}: {body}"
    print(f"  -> PASS: Invalid payloads rejected with HTTP 400")

    # 5. Legitimate Event Ingestion
    print("\n[STEP 5] Ingesting genuine events for User A and User B...")
    user_a_event_1_id = str(uuid.uuid4())
    events_to_ingest = [
        # User A events (4 events)
        {
            "event_id": user_a_event_1_id,
            "event_type": "DOCUMENT_UPLOADED",
            "source_service": "KNOWLEDGE_SERVICE",
            "occurred_at": now_iso,
            "actor_id": USER_A_ID,
            "status": "SUCCESS",
            "resource_id": str(uuid.uuid4()),
            "duration_ms": 150
        },
        {
            "event_id": str(uuid.uuid4()),
            "event_type": "DOCUMENT_PROCESSED",
            "source_service": "PROCESSING_SERVICE",
            "occurred_at": now_iso,
            "actor_id": USER_A_ID,
            "status": "SUCCESS",
            "resource_id": str(uuid.uuid4()),
            "duration_ms": 1250
        },
        {
            "event_id": str(uuid.uuid4()),
            "event_type": "QUERY_SUCCEEDED",
            "source_service": "RAG_SERVICE",
            "occurred_at": now_iso,
            "actor_id": USER_A_ID,
            "status": "SUCCESS",
            "resource_id": str(uuid.uuid4()),
            "duration_ms": 320,
            "input_tokens": 120,
            "output_tokens": 450,
            "model_name": "qwen2.5:7b-instruct"
        },
        {
            "event_id": str(uuid.uuid4()),
            "event_type": "DOCUMENT_FAILED",
            "source_service": "PROCESSING_SERVICE",
            "occurred_at": now_iso,
            "actor_id": USER_A_ID,
            "status": "FAILURE",
            "resource_id": str(uuid.uuid4()),
            "duration_ms": 80
        },
        # User B events (2 events)
        {
            "event_id": str(uuid.uuid4()),
            "event_type": "DOCUMENT_UPLOADED",
            "source_service": "KNOWLEDGE_SERVICE",
            "occurred_at": now_iso,
            "actor_id": USER_B_ID,
            "status": "SUCCESS",
            "resource_id": str(uuid.uuid4()),
            "duration_ms": 200
        },
        {
            "event_id": str(uuid.uuid4()),
            "event_type": "QUERY_SUCCEEDED",
            "source_service": "RAG_SERVICE",
            "occurred_at": now_iso,
            "actor_id": USER_B_ID,
            "status": "SUCCESS",
            "resource_id": str(uuid.uuid4()),
            "duration_ms": 400,
            "input_tokens": 80,
            "output_tokens": 200,
            "model_name": "qwen2.5:7b-instruct"
        }
    ]

    for ev in events_to_ingest:
        status, body = http_request(
            f"{ANALYTICS_DIRECT_URL}/internal/analytics/events",
            method="POST",
            headers={"X-Internal-Service-Secret": INTERNAL_SERVICE_SECRET},
            body=ev
        )
        assert status == 201, f"Expected 201 for event ingestion, got {status}: {body}"
        assert body.get("duplicate") is False, f"Expected duplicate=False, got: {body}"
        assert body.get("id") is not None, f"Expected non-null record id, got: {body}"
    print(f"  -> PASS: Ingested {len(events_to_ingest)} distinct events successfully.")

    # Ingest using legacy header X-Internal-Secret as well (5th event for User A)
    legacy_ev = {
        "event_id": str(uuid.uuid4()),
        "event_type": "QUERY_EXECUTED",
        "source_service": "RAG_SERVICE",
        "occurred_at": now_iso,
        "actor_id": USER_A_ID,
        "status": "SUCCESS",
        "resource_id": str(uuid.uuid4()),
        "duration_ms": 110
    }
    status, body = http_request(
        f"{ANALYTICS_DIRECT_URL}/internal/analytics/events",
        method="POST",
        headers={"X-Internal-Secret": INTERNAL_SERVICE_SECRET},
        body=legacy_ev
    )
    assert status == 201, f"Expected 201 using legacy X-Internal-Secret, got {status}: {body}"
    assert body.get("duplicate") is False
    print("  -> PASS: Legacy X-Internal-Secret header accepted.")

    # 6. Idempotency & Duplicate Event Handling
    print("\n[STEP 6] Testing idempotency & duplicate event deduplication...")
    duplicate_payload = dict(events_to_ingest[0])
    duplicate_payload["duration_ms"] = 99999  # Attempt modification
    status, body = http_request(
        f"{ANALYTICS_DIRECT_URL}/internal/analytics/events",
        method="POST",
        headers={"X-Internal-Service-Secret": INTERNAL_SERVICE_SECRET},
        body=duplicate_payload
    )
    assert status == 200, f"Expected 200 for duplicate event, got {status}: {body}"
    assert body.get("duplicate") is True, f"Expected duplicate=True, got: {body}"
    print(f"  -> PASS: Duplicate event caught idempotently: {body}")

    # 7. User Data Isolation & Aggregation Verification
    print("\n[STEP 7] Testing User-Level Data Isolation via JWT...")
    user_a_jwt = mint_jwt(USER_A_ID, "usera", ["ROLE_USER"])
    user_b_jwt = mint_jwt(USER_B_ID, "userb", ["ROLE_USER"])
    admin_jwt = mint_jwt(ADMIN_USER_ID, "adminuser", ["ROLE_ADMIN"])

    # 7a. User A calling /api/analytics/me
    status, user_a_metrics = http_request(
        f"{ANALYTICS_DIRECT_URL}/api/analytics/me",
        headers={"Authorization": f"Bearer {user_a_jwt}"}
    )
    assert status == 200, f"Expected 200 for User A /me, got {status}: {user_a_metrics}"
    assert user_a_metrics.get("user_id") == USER_A_ID, f"User ID mismatch: {user_a_metrics}"
    assert user_a_metrics.get("documents", {}).get("uploaded") == 1
    assert user_a_metrics.get("documents", {}).get("processed") == 1
    assert user_a_metrics.get("documents", {}).get("failed") == 1
    assert user_a_metrics.get("queries", {}).get("succeeded") == 1
    assert user_a_metrics.get("queries", {}).get("total") == 2
    assert len(user_a_metrics.get("recent_activities", [])) == 5
    print(f"  -> PASS: User A /me metrics verified: uploaded={user_a_metrics['documents']['uploaded']}, processed={user_a_metrics['documents']['processed']}, queries_total={user_a_metrics['queries']['total']}, queries_succeeded={user_a_metrics['queries']['succeeded']}, recent={len(user_a_metrics['recent_activities'])}")

    # 7b. User A calling /api/analytics/user/{userA}
    status, user_a_explicit = http_request(
        f"{ANALYTICS_DIRECT_URL}/api/analytics/user/{USER_A_ID}",
        headers={"Authorization": f"Bearer {user_a_jwt}"}
    )
    assert status == 200, f"Expected 200 for User A explicit endpoint, got {status}: {user_a_explicit}"
    assert user_a_explicit.get("documents", {}).get("uploaded") == 1

    # 7c. User A attempting to access User B's metrics (ISOLATION CHECK)
    status, body = http_request(
        f"{ANALYTICS_DIRECT_URL}/api/analytics/user/{USER_B_ID}",
        headers={"Authorization": f"Bearer {user_a_jwt}"}
    )
    assert status == 403, f"Expected 403 Forbidden for cross-user access, got {status}: {body}"
    print(f"  -> PASS: Cross-user data access strictly blocked with HTTP 403: {body.get('message')}")

    # 7d. User B calling /api/analytics/me
    status, user_b_metrics = http_request(
        f"{ANALYTICS_DIRECT_URL}/api/analytics/me",
        headers={"Authorization": f"Bearer {user_b_jwt}"}
    )
    assert status == 200, f"Expected 200 for User B /me, got {status}: {user_b_metrics}"
    assert user_b_metrics.get("user_id") == USER_B_ID
    assert user_b_metrics.get("documents", {}).get("uploaded") == 1
    assert user_b_metrics.get("documents", {}).get("processed") == 0
    assert user_b_metrics.get("queries", {}).get("succeeded") == 1
    assert user_b_metrics.get("queries", {}).get("total") == 1
    assert len(user_b_metrics.get("recent_activities", [])) == 2
    print(f"  -> PASS: User B /me metrics verified: uploaded={user_b_metrics['documents']['uploaded']}, queries={user_b_metrics['queries']['succeeded']}, recent={len(user_b_metrics['recent_activities'])}")

    # 7e. Regular User calling System Dashboard (RBAC CHECK)
    status, body = http_request(
        f"{ANALYTICS_DIRECT_URL}/api/analytics/dashboard",
        headers={"Authorization": f"Bearer {user_a_jwt}"}
    )
    assert status == 403, f"Expected 403 Forbidden for non-admin on global dashboard, got {status}: {body}"
    print(f"  -> PASS: Global dashboard access blocked for regular user with HTTP 403")

    # 7f. Admin calling System Dashboard
    status, admin_dashboard = http_request(
        f"{ANALYTICS_DIRECT_URL}/api/analytics/dashboard",
        headers={"Authorization": f"Bearer {admin_jwt}"}
    )
    assert status == 200, f"Expected 200 for Admin dashboard, got {status}: {admin_dashboard}"
    assert admin_dashboard.get("documents", {}).get("processed") == 1
    assert admin_dashboard.get("documents", {}).get("failed") == 1
    assert admin_dashboard.get("queries", {}).get("succeeded") == 2
    assert admin_dashboard.get("queries", {}).get("total") == 3
    assert admin_dashboard.get("users", {}).get("active_users") == 2
    print(f"  -> PASS: Admin system dashboard returns correct global aggregations (active_users={admin_dashboard['users']['active_users']}, queries_total={admin_dashboard['queries']['total']}, queries_succeeded={admin_dashboard['queries']['succeeded']})")

    # 7g. Admin accessing User A's individual metrics
    status, admin_view_a = http_request(
        f"{ANALYTICS_DIRECT_URL}/api/analytics/user/{USER_A_ID}",
        headers={"Authorization": f"Bearer {admin_jwt}"}
    )
    assert status == 200, f"Expected 200 for Admin viewing user metrics, got {status}: {admin_view_a}"
    assert admin_view_a.get("documents", {}).get("uploaded") == 1
    print(f"  -> PASS: Admin authorized to view individual user analytics.")

    # 8. Direct PostgreSQL Schema & Index Verification
    print("\n[STEP 8] Verifying PostgreSQL schema, data rows, and composite indexes in analytics_integration_db...")
    count_rows = run_psql("SELECT count(*) FROM analytics_events;")
    assert count_rows == "7", f"Expected 7 rows in analytics_events, got {count_rows}"

    user_a_rows = run_psql(f"SELECT count(*) FROM analytics_events WHERE actor_id = '{USER_A_ID}';")
    assert user_a_rows == "5", f"Expected 5 rows for User A, got {user_a_rows}"

    # Verify index exists
    index_check = run_psql(
        "SELECT indexname FROM pg_indexes WHERE tablename = 'analytics_events' AND indexname = 'idx_analytics_events_actor_occurred';"
    )
    assert index_check == "idx_analytics_events_actor_occurred", f"Expected composite index to exist, got: {index_check}"
    print(f"  -> PASS: PostgreSQL verification: 7 rows total, 5 for User A, composite index confirmed.")

    print("\n" + "=" * 80)
    print("ALL LIVE ANALYTICS SERVICE INTEGRATION TESTS PASSED SUCCESSFULLY!")
    print("=" * 80)


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        import traceback
        print(f"\n[FAILURE] Test failed: {e}", file=sys.stderr)
        traceback.print_exc()
        sys.exit(1)
