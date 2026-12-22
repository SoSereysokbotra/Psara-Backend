-- P10-T9: a promotion slide is paid through PayWay before promotion-service sets isPaid (BR-47, Q-09).
-- payment_intents.promotion_slide_id already exists (V2); one intent per slide, many PayWay attempts.
ALTER TABLE payway_transactions ADD COLUMN promotion_slide_id UUID;

CREATE UNIQUE INDEX ux_payment_intents_slide ON payment_intents (promotion_slide_id)
    WHERE promotion_slide_id IS NOT NULL;
