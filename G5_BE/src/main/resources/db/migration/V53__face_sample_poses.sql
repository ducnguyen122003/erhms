-- Guided Face ID registration: one registration is either five camera angles (front, left, right, up, down)
-- captured automatically, or a single uploaded portrait (front). The angle of each sample is kept so staff see
-- which photo is which and the frontal photo is used as the learner's picture. Samples registered earlier have
-- no recorded angle, except uploaded portraits, which are frontal by definition.
ALTER TABLE face_samples ADD COLUMN pose VARCHAR(10);
ALTER TABLE face_samples ADD CONSTRAINT ck_face_sample_pose CHECK (pose IS NULL OR pose IN ('FRONT', 'LEFT', 'RIGHT', 'UP', 'DOWN'));
UPDATE face_samples SET pose='FRONT' WHERE source='UPLOAD';
