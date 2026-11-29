ALTER TABLE m_equipment_group ALTER COLUMN name SET DATA TYPE VARCHAR(160);
ALTER TABLE m_equipment_group ALTER COLUMN name_key SET DATA TYPE VARCHAR(160);

-- Classify existing untyped inventory by the names already entered by IT.
INSERT INTO m_equipment_group(id,code,name,name_key)
SELECT CAST('38000000-0000-0000-0000-' || LPAD(CAST(type_number AS VARCHAR),12,'0') AS UUID),
       'TB-TU-DONG-' || CAST(type_number AS VARCHAR), name, name_key
FROM (
    SELECT names.*, ROW_NUMBER() OVER (ORDER BY names.name_key) AS type_number
    FROM (
        SELECT MIN(TRIM(a.name)) AS name, LOWER(TRIM(a.name)) AS name_key
        FROM equipment_assets a
        WHERE a.equipment_group_id IS NULL AND TRIM(a.name)<>''
        GROUP BY LOWER(TRIM(a.name))
    ) names
    WHERE NOT EXISTS (SELECT 1 FROM m_equipment_group g WHERE g.name_key=names.name_key)
) numbered;

UPDATE equipment_assets
SET equipment_group_id=(SELECT g.id FROM m_equipment_group g WHERE g.name_key=LOWER(TRIM(equipment_assets.name)))
WHERE equipment_group_id IS NULL AND TRIM(name)<>'';

CREATE INDEX idx_equipment_loans_request ON equipment_loans(request_id);
CREATE INDEX idx_equipment_loans_asset_returned ON equipment_loans(asset_id,returned_at);
