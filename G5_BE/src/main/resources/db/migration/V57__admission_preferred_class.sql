ALTER TABLE consultation_registrations
    ADD COLUMN preferred_class_id UUID REFERENCES training_classes(id) ON DELETE SET NULL;
