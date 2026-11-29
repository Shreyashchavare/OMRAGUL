"""
OMNIRAG V7 Batch 2 — Real End-to-End Notification Workflow Test
Target: http://localhost:18080 (Gateway Service) & notification_integration_db

Verifies real end-to-end application workflow:
1. User A uploads a document via Gateway POST /api/v1/documents.
2. User A submits a processing job via Gateway POST /api/v1/processing/jobs.
3. Processing Service executes multimodal processing, text extraction, chunking, and embedding.
4. On job completion, DefaultProcessingOrchestrator invokes NotificationServiceClient.
5. Notification Service ingests the event idempotently into notification_integration_db.
6. User A retrieves notifications through Gateway (GET /api/notifications and /api/v1/notifications).
7. User A checks unread count (GET /api/notifications/unread-count).
8. Strict User Isolation: User B cannot view or modify User A's notification (HTTP 404).
9. User A marks notification as read via Gateway (PATCH /api/notifications/{id}/read).
10. Unread count drops to 0.
11. User A deletes the notification via Gateway (DELETE /api/notifications/{id}).
12. Verified deleted in PostgreSQL database.
"""

import json
import os
import subprocess
import time
import urllib.request
import urllib.error
import uuid
import jwt

GATEWAY_URL = "http://localhost:18080"
PRIVATE_KEY_PATH = "secrets/private_key.pem"

USER_A_ID = "77777777-7777-7777-7777-777777777777"
USER_B_ID = "88888888-8888-8888-8888-888888888888"

KB_ID = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee"
DOC_ID = "ffffffff-ffff-ffff-ffff-ffffffffffff"
DOC_STORAGE_FILENAME = "v7_notification_doc.pdf"


def run_psql(database: str, query: str) -> str:
    cmd = [
        "docker", "exec", "omragul-integration-postgres",
        "psql", "-U", "omragul_test_user", "-d", database, "-t", "-A", "-c", query
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, check=True)
    return res.stdout.strip()


def mint_client_jwt(user_id: str, role: str = "ROLE_USER", username: str = "e2e_tester") -> str:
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
        "text = ('OMRAGUL Enterprise Notification Service End-to-End Workflow Verification Document. '\n"
        "        'This document confirms that processing pipeline completion successfully dispatches '\n"
        "        'a real notification to the notification microservice.')\n"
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
    print(f"[SETUP] Document file /app/storage/{DOC_STORAGE_FILENAME} confirmed present.")


def cleanup():
    print("\n[CLEANUP] Cleaning up test state across integration databases...")
    try:
        run_psql("notification_integration_db", f"DELETE FROM notifications WHERE recipient_id IN ('{USER_A_ID}', '{USER_B_ID}');")
        run_psql("processing_integration_db", f"DELETE FROM processing_jobs WHERE knowledge_base_id = '{KB_ID}';")
        run_psql("knowledge_integration_db", f"DELETE FROM documents WHERE knowledge_base_id = '{KB_ID}';")
        run_psql("knowledge_integration_db", f"DELETE FROM knowledge_bases WHERE id = '{KB_ID}';")
        print("[CLEANUP] Done.")
    except Exception as e:
        print(f"[CLEANUP ERROR] {e}")


def main():
    print("=" * 80)
    print("OMNIRAG V7 BATCH 2 — REAL END-TO-END NOTIFICATION WORKFLOW TEST")
    print(f"Gateway URL: {GATEWAY_URL}")
    print("=" * 80)

    try:
        cleanup()
        ensure_pdf_stored()

        token_user_a = mint_client_jwt(USER_A_ID, "ROLE_USER", "user_a")
        token_user_b = mint_client_jwt(USER_B_ID, "ROLE_USER", "user_b")

        # 1. Setup KB in knowledge service
        print("\n[STEP 1] Creating Knowledge Base in knowledge_integration_db...")
        run_psql("knowledge_integration_db",
            f"INSERT INTO knowledge_bases (id, name, slug, owner_id, visibility, status) "
            f"VALUES ('{KB_ID}', 'V7 Notification E2E KB', 'v7-notif-kb', '{USER_A_ID}', 'PRIVATE', 'ACTIVE');"
        )
        print(f"  -> KB Created: {KB_ID}")

        # 2. Upload document via Gateway POST /api/v1/documents
        print("\n[STEP 2] Uploading document via Gateway POST /api/v1/documents...")
        doc_payload = {
            "knowledgeBaseId": KB_ID,
            "name": "Notification E2E Verification Doc",
            "originalFilename": DOC_STORAGE_FILENAME,
            "storedFilename": DOC_STORAGE_FILENAME,
            "storagePath": DOC_STORAGE_FILENAME,
            "mimeType": "application/pdf",
            "fileSizeBytes": 1297,
            "checksum": "checksumv7notife2etestpdf12345678"
        }
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/v1/documents",
            data=json.dumps(doc_payload).encode("utf-8"),
            headers={"Content-Type": "application/json", "Authorization": f"Bearer {token_user_a}"},
            method="POST"
        )
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 200, f"Expected 200, got {resp.status}"
            doc_data = json.loads(resp.read().decode("utf-8"))
            created_doc_id = doc_data["id"]
            print(f"  -> Document created successfully: {created_doc_id}")

        # 3. Submit processing job via Gateway POST /api/v1/processing/jobs
        print("\n[STEP 3] Submitting processing job via Gateway POST /api/v1/processing/jobs...")
        job_payload = {
            "document_id": created_doc_id,
            "knowledge_base_id": KB_ID
        }
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/v1/processing/jobs",
            data=json.dumps(job_payload).encode("utf-8"),
            headers={"Content-Type": "application/json", "Authorization": f"Bearer {token_user_a}"},
            method="POST"
        )
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 201, f"Expected 201, got {resp.status}"
            job_data = json.loads(resp.read().decode("utf-8"))
            job_id = job_data["id"]
            print(f"  -> Processing job submitted: {job_id}")

        # 4. Poll until job completes
        print("\n[STEP 4] Polling processing job status until terminal state...")
        terminal = False
        final_job_status = None
        for attempt in range(1, 25):
            time.sleep(1.0)
            status_req = urllib.request.Request(
                f"{GATEWAY_URL}/api/v1/processing/jobs/{job_id}",
                headers={"Authorization": f"Bearer {token_user_a}"}
            )
            with urllib.request.urlopen(status_req) as resp:
                status_data = json.loads(resp.read().decode("utf-8"))
                st = status_data.get("status")
                stage = status_data.get("stage")
                print(f"  -> Poll #{attempt}: status={st}, stage={stage}")
                if st in ["COMPLETED", "FAILED"]:
                    terminal = True
                    final_job_status = st
                    break

        assert terminal and final_job_status == "COMPLETED", f"Processing did not complete successfully: {final_job_status}"
        print(f"  -> Processing completed: {final_job_status}")

        # 5. Confirm Notification Service received and persisted DOCUMENT_PROCESSING notification
        print("\n[STEP 5] Verifying notification in notification_integration_db...")
        # Give async call a second
        time.sleep(1.5)
        db_count = int(run_psql("notification_integration_db",
            f"SELECT count(*) FROM notifications WHERE recipient_id = '{USER_A_ID}' AND source_service = 'PROCESSING_SERVICE' AND source_event_type = 'DOCUMENT_PROCESSED';"
        ))
        print(f"  -> Notification count in DB for User A: {db_count}")
        assert db_count >= 1, "Expected at least 1 notification persisted by Notification Service!"
        print("  -> PASS: Processing Service successfully produced DOCUMENT_PROCESSED notification to Notification Service!")

        # 6. Retrieve notifications via Gateway GET /api/v1/notifications
        print("\n[STEP 6] Retrieving user notifications through Gateway GET /api/v1/notifications...")
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/v1/notifications",
            headers={"Authorization": f"Bearer {token_user_a}"}
        )
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 200
            feed = json.loads(resp.read().decode("utf-8"))
            items = feed["content"]
            assert len(items) >= 1, f"Expected >= 1 notifications, got {len(items)}"
            notification = items[0]
            notif_id = notification["id"]
            print(f"  -> Retrieved notification: ID={notif_id}, title='{notification['title']}', type={notification['type']}, read={notification['read']}")
            assert notification["recipient_id"] == USER_A_ID
            assert notification["read"] is False

        # 7. Check unread count through Gateway GET /api/notifications/unread-count
        print("\n[STEP 7] Checking unread count through Gateway GET /api/notifications/unread-count...")
        req = urllib.request.Request(
            f"{GATEWAY_URL}/api/notifications/unread-count",
            headers={"Authorization": f"Bearer {token_user_a}"}
        )
        with urllib.request.urlopen(req) as resp:
            assert resp.status == 200
            count_data = json.loads(resp.read().decode("utf-8"))
            unread_cnt = count_data["unread_count"]
            assert unread_cnt >= 1, f"Expected unread_count >= 1, got {unread_cnt}"
            print(f"  -> Unread count verified: {unread_cnt}")

        # 8. Strict User Isolation: User B cannot access User A's notification
        print("\n[STEP 8] Verifying strict User Isolation through Gateway...")
        try:
            req_cross = urllib.request.Request(
                f"{GATEWAY_URL}/api/notifications/{notif_id}",
                headers={"Authorization": f"Bearer {token_user_b}"}
            )
            urllib.request.urlopen(req_cross)
            assert False, "User B was able to access User A's notification!"
        except urllib.error.HTTPError as e:
            assert e.code == 404, f"Expected 404 for cross-user access, got {e.code}"
            print("  -> PASS: User B access denied with HTTP 404 ResourceNotFound.")

        # Also verify User B's notification feed is empty
        req_b_feed = urllib.request.Request(
            f"{GATEWAY_URL}/api/notifications",
            headers={"Authorization": f"Bearer {token_user_b}"}
        )
        with urllib.request.urlopen(req_b_feed) as resp:
            assert resp.status == 200
            b_feed = json.loads(resp.read().decode("utf-8"))
            assert len(b_feed["content"]) == 0, f"Expected 0 notifications for User B, got {len(b_feed['content'])}"
            print("  -> PASS: User B notification feed contains 0 items (100% tenant isolation).")

        # 9. Mark notification as read via Gateway PATCH /api/notifications/{id}/read
        print("\n[STEP 9] Marking notification as read via Gateway PATCH /api/notifications/{id}/read...")
        req_read = urllib.request.Request(
            f"{GATEWAY_URL}/api/notifications/{notif_id}/read",
            headers={"Authorization": f"Bearer {token_user_a}"},
            method="PATCH"
        )
        with urllib.request.urlopen(req_read) as resp:
            assert resp.status == 200
            updated_notif = json.loads(resp.read().decode("utf-8"))
            assert updated_notif["read"] is True
            assert updated_notif["read_at"] is not None
            print(f"  -> PASS: Notification marked read: {updated_notif['read_at']}")

        # 10. Check unread count is now 0
        req_count_after = urllib.request.Request(
            f"{GATEWAY_URL}/api/notifications/unread-count",
            headers={"Authorization": f"Bearer {token_user_a}"}
        )
        with urllib.request.urlopen(req_count_after) as resp:
            assert resp.status == 200
            after_count = json.loads(resp.read().decode("utf-8"))["unread_count"]
            assert after_count == 0, f"Expected unread_count 0, got {after_count}"
            print("  -> PASS: Unread count is now 0.")

        # 11. Delete notification via Gateway DELETE /api/notifications/{id}
        print("\n[STEP 11] Deleting notification via Gateway DELETE /api/notifications/{id}...")
        req_del = urllib.request.Request(
            f"{GATEWAY_URL}/api/notifications/{notif_id}",
            headers={"Authorization": f"Bearer {token_user_a}"},
            method="DELETE"
        )
        with urllib.request.urlopen(req_del) as resp:
            assert resp.status == 204
            print("  -> PASS: Notification deleted (204 No Content).")

        # Verify 404 on subsequent get
        try:
            req_check_del = urllib.request.Request(
                f"{GATEWAY_URL}/api/notifications/{notif_id}",
                headers={"Authorization": f"Bearer {token_user_a}"}
            )
            urllib.request.urlopen(req_check_del)
            assert False, "Deleted notification should return 404"
        except urllib.error.HTTPError as e:
            assert e.code == 404
            print("  -> PASS: Verified deleted notification returns 404 Not Found.")

        # 12. Direct PostgreSQL confirmation
        db_remain = int(run_psql("notification_integration_db", f"SELECT count(*) FROM notifications WHERE id = '{notif_id}';"))
        assert db_remain == 0, f"Notification {notif_id} still found in PostgreSQL!"
        print("  -> PASS: Verified notification row removed from notification_integration_db.")

        print("\n" + "=" * 80)
        print("REAL END-TO-END NOTIFICATION WORKFLOW TEST PASSED 100%!")
        print("=" * 80)

    finally:
        cleanup()


if __name__ == "__main__":
    main()
