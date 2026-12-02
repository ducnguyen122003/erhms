ALTER TABLE equipment_incidents ADD COLUMN damage_percent INTEGER
    CHECK (damage_percent IN (10,20,30,40,50,60,70,80,90,100));
