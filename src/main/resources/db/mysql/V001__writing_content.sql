CREATE TABLE works (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 title VARCHAR(200) NOT NULL,
 idea LONGTEXT NOT NULL,
 created_at DATETIME(6) NOT NULL,
 updated_at DATETIME(6) NOT NULL,
 INDEX ix_works_updated(updated_at,id)
) ENGINE=InnoDB;
CREATE TABLE conversations (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 message_count INT NOT NULL DEFAULT 0,
 created_at DATETIME(6) NOT NULL,
 updated_at DATETIME(6) NOT NULL,
 PRIMARY KEY(work_id,id), FOREIGN KEY(work_id) REFERENCES works(id),
 CHECK(message_count>=0)
) ENGINE=InnoDB;
CREATE TABLE conversation_messages (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 message_index INT NOT NULL,
 role VARCHAR(16) NOT NULL,
 content LONGTEXT NOT NULL,
 created_at DATETIME(6) NOT NULL,
 PRIMARY KEY(work_id,conversation_id,message_index),
 FOREIGN KEY(work_id,conversation_id) REFERENCES conversations(work_id,id),
 CHECK(message_index>=0), CHECK(role IN ('user','assistant'))
) ENGINE=InnoDB;
CREATE TABLE requirement_snapshots (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 version BIGINT NOT NULL,
 created_at DATETIME(6) NOT NULL,
 PRIMARY KEY(work_id,version), FOREIGN KEY(work_id) REFERENCES works(id), CHECK(version>=0)
) ENGINE=InnoDB;
CREATE TABLE requirement_items (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 requirement_version BIGINT NOT NULL,
 requirement_key VARCHAR(128) COLLATE utf8mb4_0900_as_cs NOT NULL,
 value LONGTEXT NOT NULL,
 source_conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 source_message_index INT NOT NULL,
 PRIMARY KEY(work_id,requirement_version,requirement_key),
 FOREIGN KEY(work_id,requirement_version) REFERENCES requirement_snapshots(work_id,version),
 FOREIGN KEY(work_id,source_conversation_id,source_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index)
) ENGINE=InnoDB;
CREATE TABLE outline_versions (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 version INT NOT NULL,
 content LONGTEXT NOT NULL,
 review_status VARCHAR(24) NOT NULL,
 source_conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 source_message_index INT NOT NULL,
 requirement_version BIGINT NULL,
 base_outline_version INT NULL,
 created_at DATETIME(6) NOT NULL,
 PRIMARY KEY(work_id,version), FOREIGN KEY(work_id) REFERENCES works(id),
 FOREIGN KEY(work_id,source_conversation_id,source_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index),
 FOREIGN KEY(work_id,requirement_version) REFERENCES requirement_snapshots(work_id,version),
 FOREIGN KEY(work_id,base_outline_version) REFERENCES outline_versions(work_id,version),
 CHECK(version>0), CHECK(source_message_index>=0),
 CHECK(review_status IN ('PENDING_REVIEW','ACCEPTED','SUPERSEDED'))
) ENGINE=InnoDB;
CREATE TABLE platform_selections (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 revision BIGINT NOT NULL,
 platform_id VARCHAR(64) NOT NULL,
 profile_id VARCHAR(64) NOT NULL,
 accepted_outline_version INT NOT NULL,
 requirement_version BIGINT NOT NULL,
 source_mode VARCHAR(16) NOT NULL,
 source_conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 source_message_index INT NULL,
 operation_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 skill_binding_json JSON NOT NULL,
 created_at DATETIME(6) NOT NULL,
 PRIMARY KEY(work_id,revision),
 FOREIGN KEY(work_id,accepted_outline_version) REFERENCES outline_versions(work_id,version),
 FOREIGN KEY(work_id,requirement_version) REFERENCES requirement_snapshots(work_id,version),
 FOREIGN KEY(work_id,source_conversation_id) REFERENCES conversations(work_id,id),
 FOREIGN KEY(work_id,source_conversation_id,source_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index),
 CHECK(revision>0), CHECK((source_mode='OPTION' AND source_message_index IS NULL) OR (source_mode='MESSAGE' AND source_message_index IS NOT NULL))
) ENGINE=InnoDB;
CREATE TABLE work_heads (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 requirement_version BIGINT NOT NULL DEFAULT 0,
 accepted_outline_version INT NULL,
 pending_outline_version INT NULL,
 selection_revision BIGINT NULL,
 outline_epoch BIGINT NOT NULL DEFAULT 0,
 FOREIGN KEY(work_id) REFERENCES works(id),
 FOREIGN KEY(work_id,requirement_version) REFERENCES requirement_snapshots(work_id,version),
 FOREIGN KEY(work_id,accepted_outline_version) REFERENCES outline_versions(work_id,version),
 FOREIGN KEY(work_id,pending_outline_version) REFERENCES outline_versions(work_id,version),
 FOREIGN KEY(work_id,selection_revision) REFERENCES platform_selections(work_id,revision),
 CHECK(outline_epoch>=0)
) ENGINE=InnoDB;
