-- OH-032 (ADR-0027): an optional label by which a Tenant recognises a Staff member. It lives in the
-- invitation until consumption and in the profile until the membership is terminated. The application
-- accepts only letters, marks, digits and a short punctuation list. These checks hold without it: they
-- refuse controls, ASCII signs, invisible and direction characters, and more than four ASCII digits.
-- V57 validates the two checks.
SET LOCAL lock_timeout = '5s';

ALTER TABLE workforce.staff_provisioning_intents
    ADD COLUMN staff_label text,
    ADD CONSTRAINT ck_workforce_provisioning_intent_label CHECK (
        staff_label IS NULL OR (
            char_length(staff_label) >= 1
            AND char_length(staff_label) <= 80
            AND staff_label IS NFC NORMALIZED
            AND staff_label !~ '^ | $|  '
            AND staff_label !~ '([0-9][^0-9]*){5}'
            AND staff_label !~ '[\u0001-\u001F!-&*+/:-@\[-`{-\u009F\u061C\u200B-\u200F\u2028-\u202E\u2060-\u206F\uFEFF\U000E0001-\U000E007F]'
        )
    ) NOT VALID;

ALTER TABLE workforce.staff_profiles
    ADD COLUMN staff_label text,
    ADD CONSTRAINT ck_workforce_staff_profile_label CHECK (
        staff_label IS NULL OR (
            char_length(staff_label) >= 1
            AND char_length(staff_label) <= 80
            AND staff_label IS NFC NORMALIZED
            AND staff_label !~ '^ | $|  '
            AND staff_label !~ '([0-9][^0-9]*){5}'
            AND staff_label !~ '[\u0001-\u001F!-&*+/:-@\[-`{-\u009F\u061C\u200B-\u200F\u2028-\u202E\u2060-\u206F\uFEFF\U000E0001-\U000E007F]'
        )
    ) NOT VALID;
