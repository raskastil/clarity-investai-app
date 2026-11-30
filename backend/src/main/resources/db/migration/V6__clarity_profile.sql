ALTER TABLE demo_owner
    ADD COLUMN onboarding_experience text
        CHECK (onboarding_experience IN ('NONE', 'UNDER_ONE_YEAR', 'OVER_ONE_YEAR'));
