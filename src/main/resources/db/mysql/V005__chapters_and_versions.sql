ALTER TABLE work_heads ADD COLUMN chapter_revision BIGINT NOT NULL DEFAULT 0, ADD CONSTRAINT ck_chapter_revision CHECK(chapter_revision>=0);
CREATE TABLE chapters (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 position INT NOT NULL,
 accepted_version INT NULL,
 pending_version INT NULL,
 PRIMARY KEY(work_id,id), UNIQUE KEY ux_chapter_position(work_id,position),
 FOREIGN KEY(work_id) REFERENCES works(id), CHECK(position>0)
) ENGINE=InnoDB;
CREATE TABLE chapter_versions (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 chapter_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 version INT NOT NULL,
 title VARCHAR(200) NOT NULL,
 content LONGTEXT NOT NULL,
 change_kind VARCHAR(16) NOT NULL,
 base_version INT NULL,
 restored_from_version INT NULL,
 source_conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 source_message_index INT NOT NULL,
 outline_version INT NOT NULL,
 requirement_version BIGINT NOT NULL,
 selection_revision BIGINT NOT NULL,
 preceding_versions_json JSON NOT NULL,
 model_metadata_json JSON NULL,
 created_at DATETIME(6) NOT NULL,
 PRIMARY KEY(work_id,chapter_id,version),
 FOREIGN KEY(work_id,chapter_id) REFERENCES chapters(work_id,id),
 FOREIGN KEY(work_id,chapter_id,base_version) REFERENCES chapter_versions(work_id,chapter_id,version),
 FOREIGN KEY(work_id,chapter_id,restored_from_version) REFERENCES chapter_versions(work_id,chapter_id,version),
 FOREIGN KEY(work_id,source_conversation_id,source_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index),
 FOREIGN KEY(work_id,outline_version) REFERENCES outline_versions(work_id,version),
 FOREIGN KEY(work_id,requirement_version) REFERENCES requirement_snapshots(work_id,version),
 FOREIGN KEY(work_id,selection_revision) REFERENCES platform_selections(work_id,revision),
 CHECK(version>0), CHECK(source_message_index>=0),
 CHECK(change_kind IN ('GENERATE','REVISE','RESTORE')),
 CHECK((change_kind='RESTORE' AND restored_from_version IS NOT NULL) OR (change_kind<>'RESTORE' AND restored_from_version IS NULL))
) ENGINE=InnoDB;
ALTER TABLE chapters
 ADD FOREIGN KEY(work_id,id,accepted_version) REFERENCES chapter_versions(work_id,chapter_id,version),
 ADD FOREIGN KEY(work_id,id,pending_version) REFERENCES chapter_versions(work_id,chapter_id,version);
