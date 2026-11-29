-- Negative checks. Run after data-model.sql on an EMPTY test database. Every line must print PASS.
INSERT INTO tenant VALUES ('00000000-0000-0000-0000-00000000000a'),('00000000-0000-0000-0000-00000000000b');
INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version)
SELECT '00000000-0000-0000-0000-00000000000a','11111111-1111-1111-1111-111111111111',v,100,'NGN','{}',decode(repeat('00',32),'hex'),1 FROM generate_series(1,2) v;
INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state)
VALUES ('00000000-0000-0000-0000-00000000000a','22222222-2222-2222-2222-222222222222','pv-'||repeat('a',32),'11111111-1111-1111-1111-111111111111',2,'CREATED');
INSERT INTO idempotency_key(tenant_id,idem_key,fingerprint,operation_id) VALUES ('00000000-0000-0000-0000-00000000000a','k1','\x01','22222222-2222-2222-2222-222222222222');
CREATE FUNCTION expect_fail(label text, q text) RETURNS text LANGUAGE plpgsql AS $$
BEGIN EXECUTE q; SET CONSTRAINTS ALL IMMEDIATE; RETURN 'FAIL '||label;
EXCEPTION WHEN others THEN RETURN 'PASS '||label; END $$;
SELECT expect_fail('duplicate idempotency key', $q$INSERT INTO idempotency_key(tenant_id,idem_key,fingerprint,operation_id) VALUES ('00000000-0000-0000-0000-00000000000a','k1','\x02','22222222-2222-2222-2222-222222222222')$q$);
SELECT expect_fail('cross-tenant reference', $q$INSERT INTO idempotency_key(tenant_id,idem_key,fingerprint,operation_id) VALUES ('00000000-0000-0000-0000-00000000000b','k2','\x01','22222222-2222-2222-2222-222222222222')$q$);
INSERT INTO execution_permit(tenant_id,permit_id,operation_id,intent_digest,provider_id,evidence,expires_at) VALUES ('00000000-0000-0000-0000-00000000000a',gen_random_uuid(),'22222222-2222-2222-2222-222222222222','\x00','fake','{}',now());
SELECT expect_fail('second open permit', $q$INSERT INTO execution_permit(tenant_id,permit_id,operation_id,intent_digest,provider_id,evidence,expires_at) VALUES ('00000000-0000-0000-0000-00000000000a',gen_random_uuid(),'22222222-2222-2222-2222-222222222222','\x00','fake','{}',now())$q$);
SET ROLE payvouch_runtime;
SELECT 'role set';
RESET ROLE;
SELECT CASE WHEN has_table_privilege('payvouch_runtime','operation_event','UPDATE') OR has_table_privilege('payvouch_runtime','operation_event','DELETE') THEN 'FAIL' ELSE 'PASS' END || ' history is not rewritable';
SELECT CASE WHEN count(*)=2 THEN 'PASS' ELSE 'FAIL' END || ' two intent versions stored' FROM payment_intent;
