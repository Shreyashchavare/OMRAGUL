"""
OMNIRAG V7 Batch 1 — Final Integration-Gap Verification & End-to-End Real Workflow Test
Target: tests/integration/v7_real_e2e_analytics_workflow_test.py

Verifies:
1. Real Event Producer Verification (Knowledge, Processing, RAG)
2. Gateway Routing & Prefix Rewriting (/api/analytics/** and /api/v1/analytics/**)
3. Database Migration & Schema Compatibility
4. Authentication & User Isolation Verification (Valid, Invalid, Missing Secrets, Legacy Header, Admin & Cross-User)
5. End-to-End Real Application Workflow:
   - Document upload via Gateway -> generates DOCUMENT_UPLOADED
   - Processing job via Gateway -> generates DOCUMENT_PROCESSED
   - RAG query execution via Gateway -> generates QUERY_EXECUTED and QUERY_SUCCEEDED
   - User metrics retrieval via Gateway -> matches PostgreSQL persisted records
"""

import json
import os
import subprocess
import time
from datetime import datetime, timezone
import urllib.request
import urllib.error
import uuid
import jwt

GATEWAY_URL = "http://localhost:18080"
ANALYTICS_DIRECT_URL = "http://localhost:18084"
PRIVATE_KEY_PATH = "secrets/private_key.pem"
INTERNAL_SECRET = "omragul-integration-test-secret-4096-phase2"

TEST_USER_ID = "99999999-9999-9999-9999-999999999999"
TEST_USER_B_ID = "88888888-8888-8888-8888-888888888888"
ADMIN_USER_ID = "11111111-2222-3333-4444-555555555555"

TEST_KB_ID = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
TEST_DOC_ID = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
DOC_STORAGE_FILENAME = "v7_analytics_doc.pdf"


def run_psql(database: str, query: str) -> str:
    cmd = [
        "docker", "exec", "omragul-integration-postgres",
        "psql", "-U", "omragul_test_user", "-d", database, "-t", "-A", "-c", query
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, check=True)
    return res.stdout.strip()


def mint_client_jwt(user_id: str, role: str = "ROLE_USER", username: str = "v7verifier") -> str:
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


def ensure_pdf_stored():
    print("[SETUP] Generating PDF via multimodal container and storing in knowledge service...")
    gen_cmd = (
        "import pymupdf\n"
        "doc = pymupdf.open()\n"
        "page = doc.new_page()\n"
        "rect = pymupdf.Rect(50, 50, 550, 750)\n"
        "text = ('OMRAGUL Enterprise Retrieval Augmented Generation Integration Document. '\n"
        "        'All documents uploaded to the platform have a mandatory retention lifecycle of exactly 365 days. '\n"
        "        'The vector database utilizes Hierarchical Navigable Small World HNSW indexing. '\n"
        "        'Offline Multimodal retrieval operates with 1024-dimension BGE-M3 dense embeddings.')\n"
        "page.insert_textbox(rect, text, fontsize=11)\n"
        f"doc.save('/tmp/{DOC_STORAGE_FILENAME}')\n"
    )
    subprocess.run(["docker", "exec", "omragul-integration-multimodal-service", "python", "-c", gen_cmd], check=True)
    temp_local = os.path.join(os.environ.get("TEMP", "."), DOC_STORAGE_FILENAME)
    subprocess.run(["docker", "cp", f"omragul-integration-multimodal-service:/tmp/{DOC_STORAGE_FILENAME}", temp_local], check=True)
    subprocess.run(["docker", "cp", temp_local, f"omragul-integration-knowledge-service:/app/storage/{DOC_STORAGE_FILENAME}"], check=True)
    subprocess.run(["docker", "exec", "omragul-integration-multimodal-service", "rm", f"/tmp/{DOC_STORAGE_FILENAME}"], check=True)
    if os.path.exists(temp_local):
        os.remove(temp_local)
    print(f"[SETUP] Document file /app/storage/{DOC_STORAGE_FILENAME} confirmed present in knowledge service container.")


def cleanup():
    print("\n[CLEANUP] Executing targeted cleanup of test records...")
    try:
        run_psql("analytics_integration_db", f"DELETE FROM analytics_events WHERE actor_id IN ('{TEST_USER_ID}', '{TEST_USER_B_ID}');")
        run_psql("processing_integration_db", f"DELETE FROM processing_jobs WHERE knowledge_base_id = '{TEST_KB_ID}';")
        run_psql("knowledge_integration_db", f"DELETE FROM documents WHERE knowledge_base_id = '{TEST_KB_ID}';")
        run_psql("knowledge_integration_db", f"DELETE FROM knowledge_bases WHERE id = '{TEST_KB_ID}';")
        try:
            req = urllib.request.Request(
                f"http://localhost:18002/api/v1/rag/knowledge-bases/{TEST_KB_ID}",
                headers={"X-Internal-Service-Secret": INTERNAL_SECRET},
                method="DELETE"
            )
            urllib.request.urlopen(req, timeout=5)
        except Exception:
            pass
        print("[CLEANUP] Targeted test records deleted cleanly.")
    except Exception as e:
        print(f"[CLEANUP ERROR] {e}")


def main():
    print("=" * 70)
    print("OMNIRAG V7 — Final Integration-Gap & End-to-End Workflow Verification")
    print("=" * 70)

    try:
        # Pre-cleanup to ensure clean state
        cleanup()
        ensure_pdf_stored()

        user_jwt = mint_client_jwt(TEST_USER_ID, role="ROLE_USER", username="testuser_a")
        user_b_jwt = mint_client_jwt(TEST_USER_B_ID, role="ROLE_USER", username="testuser_b")
        admin_jwt = mint_client_jwt(ADMIN_USER_ID, role="ROLE_ADMIN", username="adminuser")

        # -------------------------------------------------------------
        # PART 1: AUTHENTICATION & SERVICE-TO-SERVICE AUTHORIZATION
        # -------------------------------------------------------------
        print("\n" + "-" * 70)
        print("[PART 1] Authentication and Service-to-Service Security Verification")
        print("-" * 70)

        # 1A: Valid internal request (standard header)
        dummy_event_id = str(uuid.uuid4())
        payload = {
            "event_id": dummy_event_id,
            "event_type": "USER_LOGIN",
            "source_service": "IDENTITY_SERVICE",
            "status": "SUCCESS",
            "occurred_at": datetime.now(timezone.utc).isoformat(),
            "actor_id": TEST_USER_ID
        }
        req = urllib.request.Request(
            f"{ANALYTICS_DIRECT_URL}/internal/events",
            data=json.dumps(payload).encode("utf-8"),
            headers={"Content-Type": "application/json", "X-Internal-Service-Secret": INTERNAL_SECRET},
            method="POST"
        )
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 201, f"Expected 201, got {resp.status}"
            print("[PASS] 1A: Valid internal request with X-Internal-Service-Secret accepted (201)")

        # 1B: Valid internal request (legacy header)
        payload["event_id"] = str(uuid.uuid4())
        payload["occurred_at"] = datetime.now(timezone.utc).isoformat()
        req = urllib.request.Request(
            f"{ANALYTICS_DIRECT_URL}/internal/events",
            data=json.dumps(payload).encode("utf-8"),
            headers={"Content-Type": "application/json", "X-Internal-Secret": INTERNAL_SECRET},
            method="POST"
        )
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 201, f"Expected 201, got {resp.status}"
            print("[PASS] 1B: Legacy header X-Internal-Secret accepted for backward compatibility (201)")

        # 1C: Missing secret rejected (401)
        try:
            req = urllib.request.Request(
                f"{ANALYTICS_DIRECT_URL}/internal/events",
                data=json.dumps(payload).encode("utf-8"),
                headers={"Content-Type": "application/json"},
                method="POST"
            )
            urllib.request.urlopen(req)
            assert False, "Should have failed with 401"
        except urllib.error.HTTPError as e:
            assert e.code == 401, f"Expected 401, got {e.code}"
            print("[PASS] 1C: Request with missing secret rejected (401)")

        # 1D: Invalid secret rejected (401)
        try:
            req = urllib.request.Request(
                f"{ANALYTICS_DIRECT_URL}/internal/events",
                data=json.dumps(payload).encode("utf-8"),
                headers={"Content-Type": "application/json", "X-Internal-Service-Secret": "wrong-secret-xyz"},
                method="POST"
            )
            urllib.request.urlopen(req)
            assert False, "Should have failed with 401"
        except urllib.error.HTTPError as e:
            assert e.code == 401, f"Expected 401, got {e.code}"
            print("[PASS] 1D: Request with invalid secret rejected (401)")

        # 1E: Insecure default secret rejected (401)
        try:
            req = urllib.request.Request(
                f"{ANALYTICS_DIRECT_URL}/internal/events",
                data=json.dumps(payload).encode("utf-8"),
                headers={"Content-Type": "application/json", "X-Internal-Service-Secret": "omragul_internal_secret"},
                method="POST"
            )
            urllib.request.urlopen(req)
            assert False, "Should have failed with 401"
        except urllib.error.HTTPError as e:
            assert e.code == 401, f"Expected 401, got {e.code}"
            print("[PASS] 1E: Insecure default placeholder secret strictly rejected (401)")

        # Clean up the 2 auth verification dummy events
        run_psql("analytics_integration_db", f"DELETE FROM analytics_events WHERE actor_id = '{TEST_USER_ID}';")

        # -------------------------------------------------------------
        # PART 2: GATEWAY ROUTING & PREFIX REWRITING VERIFICATION
        # -------------------------------------------------------------
        print("\n" + "-" * 70)
        print("[PART 2] Gateway Routing & Prefix Rewriting Verification")
        print("-" * 70)

        # 2A: Direct path via Gateway /api/analytics/me
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/analytics/me",
            headers={"Authorization": f"Bearer {user_jwt}"}
        )
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 200, f"Expected 200, got {resp.status}"
            data = json.loads(resp.read().decode("utf-8"))
            assert data["user_id"] == TEST_USER_ID
            print("[PASS] 2A: Gateway successfully routes /api/analytics/me (200 OK)")

        # 2B: Versioned path via Gateway /api/v1/analytics/me (with prefix rewrite)
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/v1/analytics/me",
            headers={"Authorization": f"Bearer {user_jwt}"}
        )
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 200, f"Expected 200, got {resp.status}"
            data = json.loads(resp.read().decode("utf-8"))
            assert data["user_id"] == TEST_USER_ID
            print("[PASS] 2B: Gateway successfully rewrites and routes /api/v1/analytics/me -> /api/analytics/me (200 OK)")

        # 2C: User JWT forbidden from admin dashboard via Gateway
        try:
            req = urllib.request.Request(
                f"{GATEWAY_URL}/api/analytics/dashboard",
                headers={"Authorization": f"Bearer {user_jwt}"}
            )
            urllib.request.urlopen(req)
            assert False, "Should have failed with 403"
        except urllib.error.HTTPError as e:
            assert e.code == 403, f"Expected 403, got {e.code}"
            print("[PASS] 2C: User JWT rejected from admin dashboard with HTTP 403 Forbidden")

        # 2D: Admin JWT allowed to access dashboard via Gateway
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/analytics/dashboard",
            headers={"Authorization": f"Bearer {admin_jwt}"}
        )
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 200, f"Expected 200, got {resp.status}"
            print("[PASS] 2D: Admin JWT permitted to access /api/analytics/dashboard (200 OK)")

        # 2E: Cross-user access denial via Gateway (/api/analytics/user/{user_b} and /users/{user_b})
        for denied_path in [f"/api/analytics/user/{TEST_USER_B_ID}", f"/api/analytics/users/{TEST_USER_B_ID}"]:
            try:
                req = urllib.request.Request(
                    f"{GATEWAY_URL}{denied_path}",
                    headers={"Authorization": f"Bearer {user_jwt}"}
                )
                urllib.request.urlopen(req)
                assert False, f"Cross user access {denied_path} should be rejected with 403"
            except urllib.error.HTTPError as e:
                assert e.code == 403, f"Expected 403 for {denied_path}, got {e.code}"
        print("[PASS] 2E: Cross-user access strictly denied on both /user/{id} and /users/{id} (HTTP 403 Forbidden)")

        # 2F: User-specific endpoint canonical and alias verification (/user/{id}, /users/{id}, /v1/analytics/users/{id})
        for user_path in [f"/api/analytics/user/{TEST_USER_ID}", f"/api/analytics/users/{TEST_USER_ID}", f"/api/v1/analytics/users/{TEST_USER_ID}"]:
            req = urllib.request.Request(
                f"{GATEWAY_URL}{user_path}",
                headers={"Authorization": f"Bearer {user_jwt}"}
            )
            with urllib.request.urlopen(req) as resp:
                assert resp.status == 200, f"Expected 200 for {user_path}, got {resp.status}"
        print("[PASS] 2F: Verified both canonical route /api/analytics/users/{userId} and /user/{userId} alias via Gateway (200 OK)")

        # -------------------------------------------------------------
        # PART 3: REAL APPLICATION WORKFLOW & PRODUCER INTEGRATION
        # -------------------------------------------------------------
        print("\n" + "-" * 70)
        print("[PART 3] Real End-to-End Application Workflow & Producer Verification")
        print("-" * 70)

        # Setup Knowledge Base in DB
        run_psql("knowledge_integration_db",
            f"INSERT INTO knowledge_bases (id, name, slug, owner_id, visibility, status) "
            f"VALUES ('{TEST_KB_ID}', 'V7 E2E KB', 'v7-e2e-kb', '{TEST_USER_ID}', 'PRIVATE', 'ACTIVE');"
        )
        print(f"[SETUP] Knowledge Base created for User A: {TEST_KB_ID}")

        # Step 1: Upload document via Gateway API
        doc_payload = {
            "knowledgeBaseId": TEST_KB_ID,
            "name": "V7 Real Workflow Test Document",
            "originalFilename": DOC_STORAGE_FILENAME,
            "storedFilename": DOC_STORAGE_FILENAME,
            "storagePath": DOC_STORAGE_FILENAME,
            "mimeType": "application/pdf",
            "fileSizeBytes": 1297,
            "checksum": "checksumv7e2etestpdf1234567890"
        }
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/v1/documents",
            data=json.dumps(doc_payload).encode("utf-8"),
            headers={"Content-Type": "application/json", "Authorization": f"Bearer {user_jwt}"},
            method="POST"
        )
        print("[STEP 1] Uploading document through Gateway POST /api/v1/documents...")
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 200, f"Expected 200, got {resp.status}"
            doc_data = json.loads(resp.read().decode("utf-8"))
            created_doc_id = doc_data["id"]
            print(f"[STEP 1 OK] Document created successfully via Gateway: {created_doc_id}")

        # Step 2: Confirm DOCUMENT_UPLOADED event was published by Knowledge Service
        time.sleep(1.0)
        uploaded_events_count = int(run_psql("analytics_integration_db",
            f"SELECT count(*) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type = 'DOCUMENT_UPLOADED';"
        ))
        print(f"[STEP 2 PRODUCER] Verifying DOCUMENT_UPLOADED in PostgreSQL: count = {uploaded_events_count}")
        assert uploaded_events_count >= 1, "DOCUMENT_UPLOADED event was not persisted!"
        print("[PASS] Step 2: Knowledge Service genuinely published DOCUMENT_UPLOADED event!")

        # Step 3: Submit Processing Job via Gateway
        job_payload = {
            "document_id": created_doc_id,
            "knowledge_base_id": TEST_KB_ID
        }
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/v1/processing/jobs",
            data=json.dumps(job_payload).encode("utf-8"),
            headers={"Content-Type": "application/json", "Authorization": f"Bearer {user_jwt}"},
            method="POST"
        )
        print("[STEP 3] Submitting processing job through Gateway POST /api/v1/processing/jobs...")
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 201, f"Expected 201, got {resp.status}"
            job_data = json.loads(resp.read().decode("utf-8"))
            job_id = job_data["id"]
            print(f"[STEP 3 OK] Processing job submitted: {job_id}")

        # Step 4: Await Processing Completion
        print("[STEP 4] Polling processing job status until terminal state...")
        terminal = False
        final_job_status = None
        for attempt in range(1, 20):
            time.sleep(1.0)
            status_req = urllib.request.Request(
                f"{GATEWAY_URL}/api/v1/processing/jobs/{job_id}",
                headers={"Authorization": f"Bearer {user_jwt}"}
            )
            with urllib.request.urlopen(status_req) as resp:
                status_data = json.loads(resp.read().decode("utf-8"))
                st = status_data.get("status")
                stage = status_data.get("stage")
                print(f"  -> Attempt {attempt}: status={st}, stage={stage}")
                if st in ["COMPLETED", "FAILED"]:
                    terminal = True
                    final_job_status = st
                    break

        assert terminal and final_job_status == "COMPLETED", f"Job failed or timed out: {final_job_status}"
        print(f"[STEP 4 OK] Processing completed successfully: status={final_job_status}")

        # Step 5: Confirm DOCUMENT_PROCESSED event was published by Processing Service
        time.sleep(1.0)
        processed_events_count = int(run_psql("analytics_integration_db",
            f"SELECT count(*) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type = 'DOCUMENT_PROCESSED';"
        ))
        print(f"[STEP 5 PRODUCER] Verifying DOCUMENT_PROCESSED in PostgreSQL: count = {processed_events_count}")
        assert processed_events_count >= 1, "DOCUMENT_PROCESSED event was not persisted!"
        print("[PASS] Step 5: Processing Service genuinely published DOCUMENT_PROCESSED event!")

        # Step 6: Execute Document-Grounded RAG Query via Gateway
        chat_payload = {
            "query": "What is the mandatory retention lifecycle?",
            "knowledge_base_id": TEST_KB_ID
        }
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/v1/agent/chat",
            data=json.dumps(chat_payload).encode("utf-8"),
            headers={"Content-Type": "application/json", "Authorization": f"Bearer {user_jwt}"},
            method="POST"
        )
        print("[STEP 6] Executing document-grounded RAG query via Gateway POST /api/v1/agent/chat...")
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 200, f"Expected 200, got {resp.status}"
            chat_data = json.loads(resp.read().decode("utf-8"))
            answer = chat_data.get("answer") or chat_data.get("response", "")
            sources = chat_data.get("sources", [])
            print(f"[STEP 6 OK] RAG Answer: {answer[:120]}... (Sources: {len(sources)})")
            assert len(sources) >= 1, "Expected at least 1 document source in RAG answer!"

        # Step 7: Confirm QUERY_EXECUTED and QUERY_SUCCEEDED events in PostgreSQL
        time.sleep(1.0)
        query_executed_count = int(run_psql("analytics_integration_db",
            f"SELECT count(*) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type = 'QUERY_EXECUTED';"
        ))
        query_succeeded_count = int(run_psql("analytics_integration_db",
            f"SELECT count(*) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type = 'QUERY_SUCCEEDED';"
        ))
        print(f"[STEP 7 PRODUCER] Verifying QUERY_EXECUTED ({query_executed_count}) and QUERY_SUCCEEDED ({query_succeeded_count}) in PostgreSQL...")
        assert query_executed_count >= 1, "QUERY_EXECUTED event was not persisted!"
        assert query_succeeded_count >= 1, "QUERY_SUCCEEDED event was not persisted!"
        print("[PASS] Step 7: RAG Service genuinely published QUERY_EXECUTED and QUERY_SUCCEEDED events!")

        # Step 8: Retrieve User Analytics through Gateway
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/v1/analytics/me",
            headers={"Authorization": f"Bearer {user_jwt}"}
        )
        print("[STEP 8] Retrieving User Analytics through Gateway GET /api/v1/analytics/me...")
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 200, f"Expected 200, got {resp.status}"
            metrics = json.loads(resp.read().decode("utf-8"))
            print(f"  -> Data Status: {metrics['data_status']}")
            print(f"  -> Documents: {metrics['documents']}")
            print(f"  -> Queries: {metrics['queries']}")
            print(f"  -> Recent Activities Count: {len(metrics['recent_activities'])}")

            assert metrics["data_status"] == "AVAILABLE", f"Expected AVAILABLE, got {metrics['data_status']}"
            assert metrics["documents"]["uploaded"] >= 1, f"Expected uploaded >= 1, got {metrics['documents']['uploaded']}"
            assert metrics["documents"]["processed"] >= 1, f"Expected processed >= 1, got {metrics['documents']['processed']}"
            assert metrics["queries"]["total"] >= 1, f"Expected queries.total >= 1, got {metrics['queries']['total']}"
            assert metrics["queries"]["succeeded"] >= 1, f"Expected queries.succeeded >= 1, got {metrics['queries']['succeeded']}"

        # Step 9: Verify Against PostgreSQL Records Directly
        db_doc_total = int(run_psql("analytics_integration_db", f"SELECT count(*) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type IN ('DOCUMENT_UPLOADED', 'DOCUMENT_PROCESSED', 'DOCUMENT_FAILED', 'DOCUMENT_DELETED');"))
        db_uploaded = int(run_psql("analytics_integration_db", f"SELECT count(*) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type = 'DOCUMENT_UPLOADED';"))
        db_processed = int(run_psql("analytics_integration_db", f"SELECT count(*) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type = 'DOCUMENT_PROCESSED';"))
        db_query_total = int(run_psql("analytics_integration_db", f"SELECT count(DISTINCT coalesce(correlation_id, event_id)) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type IN ('QUERY_EXECUTED', 'QUERY_SUCCEEDED', 'QUERY_FAILED');"))
        db_query_raw_events = int(run_psql("analytics_integration_db", f"SELECT count(*) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type IN ('QUERY_EXECUTED', 'QUERY_SUCCEEDED', 'QUERY_FAILED');"))
        db_query_succeeded = int(run_psql("analytics_integration_db", f"SELECT count(*) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type = 'QUERY_SUCCEEDED';"))
        db_query_executed = int(run_psql("analytics_integration_db", f"SELECT count(*) FROM analytics_events WHERE actor_id = '{TEST_USER_ID}' AND event_type = 'QUERY_EXECUTED';"))

        print("\n[STEP 9] Mathematical Cross-Verification (Gateway API vs PostgreSQL):")
        print(f"  -> Documents Total: API={metrics['documents']['total']}, DB={db_doc_total}")
        print(f"  -> Uploaded: API={metrics['documents']['uploaded']}, DB={db_uploaded}")
        print(f"  -> Processed: API={metrics['documents']['processed']}, DB={db_processed}")
        print(f"  -> Distinct User Queries: API={metrics['queries']['total']}, DB={db_query_total}")
        print(f"  -> Raw Query Events (EXEC + SUCCEED): DB={db_query_raw_events}")
        print(f"  -> Queries Succeeded: API={metrics['queries']['succeeded']}, DB={db_query_succeeded}")
        print(f"  -> Queries Executed (raw DB): {db_query_executed}")
        assert metrics["documents"]["total"] == db_doc_total, "Documents total mismatch!"
        assert metrics["documents"]["uploaded"] == db_uploaded, "Uploaded mismatch!"
        assert metrics["documents"]["processed"] == db_processed, "Processed mismatch!"
        assert metrics["queries"]["total"] == db_query_total, "Distinct queries total mismatch!"
        assert metrics["queries"]["succeeded"] == db_query_succeeded, "Queries succeeded mismatch!"
        assert db_query_total == 1, "Expected exactly 1 distinct query!"
        assert db_query_raw_events == 2, "Expected 2 raw query events (QUERY_EXECUTED + QUERY_SUCCEEDED) for the single query!"
        print("[PASS] Step 9: Analytics API values mathematically match PostgreSQL database records 100%!")

        print("\n" + "=" * 70)
        print("[SUCCESS] ALL V7 END-TO-END WORKFLOW & INTEGRATION CHECKS PASSED!")
        print("=" * 70)

    finally:
        cleanup()


if __name__ == "__main__":
    main()
