-- OH-046 / ADR-0032: validates the rule that V62 added NOT VALID, while concurrent writes continue. NOT NULL comes
-- after it, because the validated check already proves it and PostgreSQL then does not scan the table again.
SET LOCAL lock_timeout = '5s';

ALTER TABLE customers.customer_profiles VALIDATE CONSTRAINT ck_customer_profile_reference;
-- squawk-ignore adding-not-nullable-field -- proven by the check validated in the statement above
ALTER TABLE customers.customer_profiles ALTER COLUMN reference SET NOT NULL;
