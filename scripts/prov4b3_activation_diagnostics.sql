-- PROV-4B.3A / read-only operational aggregate diagnostics.
-- Usage: execute manually with an explicitly authorized READ-ONLY PostgreSQL role.
-- Assumes schema sixpay as used by PostgreSQL ITs. Never runs automatically.
-- No client_id, correlation_id, actor_subject, secrets or banking payloads returned.
-- A timer/age does NOT prove a worker has stopped. No write, state transition, or retry.

BEGIN READ ONLY;

SELECT status,
       COUNT(*) AS operation_count
FROM sixpay.administration_m2m_activation_operations
GROUP BY status
ORDER BY status;

SELECT status,
       CASE
         WHEN updated_at >= CURRENT_TIMESTAMP - INTERVAL '15 minutes' THEN 'under_15m'
         WHEN updated_at >= CURRENT_TIMESTAMP - INTERVAL '1 hour' THEN '15m_to_1h'
         WHEN updated_at >= CURRENT_TIMESTAMP - INTERVAL '24 hours' THEN '1h_to_24h'
         ELSE '24h_plus'
       END AS age_band,
       COUNT(*) AS operation_count
FROM sixpay.administration_m2m_activation_operations
GROUP BY status, age_band
ORDER BY status, age_band;

SELECT COUNT(*) AS operations_total,
       COUNT(*) FILTER (WHERE status = 'UNKNOWN') AS unknown_total,
       COUNT(*) FILTER (WHERE status IN ('REMOTE_IN_FLIGHT', 'SECURITY_IN_FLIGHT')) AS in_flight_total,
       COUNT(*) FILTER (WHERE status = 'COMPLETED') AS completed_total
FROM sixpay.administration_m2m_activation_operations;

COMMIT;
