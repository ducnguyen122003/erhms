CREATE TABLE equipment_handover_document_counters (
    issued_year INTEGER PRIMARY KEY,
    last_number INTEGER NOT NULL DEFAULT 0 CHECK (last_number BETWEEN 0 AND 9999)
);

ALTER TABLE equipment_requests ADD COLUMN handover_document_year INTEGER;
ALTER TABLE equipment_requests ADD COLUMN handover_document_number INTEGER;
ALTER TABLE equipment_requests ADD CONSTRAINT equipment_handover_document_number_valid CHECK (
    (handover_document_year IS NULL AND handover_document_number IS NULL)
    OR (handover_document_year IS NOT NULL AND handover_document_number IS NOT NULL
        AND handover_document_number BETWEEN 1 AND 9999)
);
ALTER TABLE equipment_requests ADD CONSTRAINT equipment_handover_document_number_unique
    UNIQUE (handover_document_year, handover_document_number);
