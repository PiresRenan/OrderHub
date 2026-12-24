-- OH-032 (ADR-0027): validates the two checks that V56 added NOT VALID, in its own transaction.
SET LOCAL lock_timeout = '5s';

ALTER TABLE workforce.staff_provisioning_intents VALIDATE CONSTRAINT ck_workforce_provisioning_intent_label;
ALTER TABLE workforce.staff_profiles VALIDATE CONSTRAINT ck_workforce_staff_profile_label;
