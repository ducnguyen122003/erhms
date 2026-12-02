ALTER TABLE deposit_refund_requests ALTER COLUMN recipient_name DROP NOT NULL;
ALTER TABLE deposit_refund_requests ALTER COLUMN bank_name DROP NOT NULL;
ALTER TABLE deposit_refund_requests ALTER COLUMN account_number DROP NOT NULL;

CREATE TABLE student_deposit_refund_preferences (
    contract_id UUID PRIMARY KEY REFERENCES training_contracts(id),
    payment_method VARCHAR(10) NOT NULL,
    account_holder VARCHAR(160),
    bank_name VARCHAR(120),
    account_number VARCHAR(34),
    submitted_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((payment_method = 'TRANSFER' AND account_holder IS NOT NULL AND bank_name IS NOT NULL AND account_number IS NOT NULL)
        OR (payment_method = 'CASH' AND account_holder IS NULL AND bank_name IS NULL AND account_number IS NULL))
);

INSERT INTO m_function(function_code,screen_code,name,path,sort_order)
VALUES ('StudentDepositRefund','StudentDepositRefund','Hoàn tiền cọc','/screens/StudentDepositRefund',220);
INSERT INTO role_function(role_id,function_code) VALUES (3,'StudentDepositRefund');
UPDATE permission_revision SET version=version+1 WHERE id=1;
