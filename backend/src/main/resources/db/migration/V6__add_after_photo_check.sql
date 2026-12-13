-- Before/after check: the landlord's "after" photo when marking a job fixed, and the AI's verdict
ALTER TABLE maintenance_requests
    ADD COLUMN after_photo_path VARCHAR(255) NULL,
    ADD COLUMN fix_check VARCHAR(30) NULL,
    ADD COLUMN fix_check_reason VARCHAR(1000) NULL,
    ADD COLUMN after_segmentation MEDIUMTEXT NULL;
