import logging
import os
import uuid
from datetime import datetime, timezone
from typing import Optional, Dict, Any
import httpx

logger = logging.getLogger(__name__)


async def publish_analytics_event(
    event_type: str,
    status: str,
    actor_id: Optional[str] = None,
    duration_ms: Optional[int] = None,
    correlation_id: Optional[str] = None,
    resource_id: Optional[str] = None,
    metadata: Optional[Dict[str, Any]] = None,
    client: Optional[httpx.AsyncClient] = None
) -> None:
    """
    Publishes an analytics event to the Analytics Service asynchronously.
    Guaranteed fail-safe: any failure is caught, logged, and will never disrupt
    or propagate as an exception to the caller.
    """
    try:
        analytics_url = os.environ.get("ANALYTICS_SERVICE_URL", "http://analytics-service-integration:8080").rstrip("/")
        secret = os.environ.get("INTERNAL_SERVICE_SECRET", "omragul-integration-test-secret-4096-phase2")

        payload = {
            "event_id": str(uuid.uuid4()),
            "event_type": event_type,
            "source_service": "RAG_SERVICE",
            "status": status,
            "occurred_at": datetime.now(timezone.utc).isoformat(),
            "actor_id": actor_id if actor_id else str(uuid.uuid4()),
            "duration_ms": duration_ms,
            "correlation_id": correlation_id,
            "resource_id": resource_id,
            "metadata": metadata or {}
        }

        headers = {
            "X-Internal-Service-Secret": secret,
            "X-Internal-Secret": secret,
            "X-Internal-Caller-Service": "rag-service",
            "Content-Type": "application/json"
        }

        if client is not None:
            resp = await client.post(f"{analytics_url}/internal/events", json=payload, headers=headers, timeout=2.0)
        else:
            async with httpx.AsyncClient(timeout=2.0) as local_client:
                resp = await local_client.post(f"{analytics_url}/internal/events", json=payload, headers=headers)

        if not resp.is_success:
            logger.warning(
                "Analytics Service rejected %s event with HTTP %d: %s",
                event_type, resp.status_code, resp.text
            )
        else:
            logger.info("Successfully published %s event to analytics-service for actor %s", event_type, actor_id)
    except Exception as e:
        logger.warning("Non-fatal: failed to publish analytics event %s: %s", event_type, str(e))
