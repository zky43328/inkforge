CREATE TABLE operations (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 kind VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 payload_json JSON NOT NULL,
 status VARCHAR(24) NOT NULL,
 result_json JSON NULL,
 failure_status INT NULL,
 effect_count INT NOT NULL DEFAULT 0,
 created_at DATETIME(6) NOT NULL,
 updated_at DATETIME(6) NOT NULL,
 PRIMARY KEY(work_id,conversation_id,id),
 FOREIGN KEY(work_id,conversation_id) REFERENCES conversations(work_id,id),
 CHECK(status IN ('RUNNING','SUCCEEDED','FAILED','INTERRUPTED'))
) ENGINE=InnoDB;
CREATE TABLE operation_keys (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 kind VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 client_id VARCHAR(128) COLLATE utf8mb4_0900_as_cs NOT NULL,
 operation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 PRIMARY KEY(work_id,conversation_id,kind,client_id),
 FOREIGN KEY(work_id,conversation_id,operation_id) REFERENCES operations(work_id,conversation_id,id)
) ENGINE=InnoDB;
CREATE TABLE operation_sources (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 kind VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 source_message_index INT NOT NULL,
 operation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 PRIMARY KEY(work_id,conversation_id,kind,source_message_index),
 FOREIGN KEY(work_id,conversation_id,source_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index),
 FOREIGN KEY(work_id,conversation_id,operation_id) REFERENCES operations(work_id,conversation_id,id)
) ENGINE=InnoDB;
CREATE TABLE requirement_change_questions (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 requirement_version BIGINT NOT NULL,
 source_message_index INT NOT NULL,
 question_message_index INT NOT NULL,
 closed BOOLEAN NOT NULL,
 state_json JSON NOT NULL,
 PRIMARY KEY(work_id,conversation_id,id),
 FOREIGN KEY(work_id,requirement_version) REFERENCES requirement_snapshots(work_id,version),
 FOREIGN KEY(work_id,conversation_id,source_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index),
 FOREIGN KEY(work_id,conversation_id,question_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index)
) ENGINE=InnoDB;
CREATE TABLE outline_clarifications (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 target_outline_version INT NOT NULL,
 status VARCHAR(24) NOT NULL,
 state_json JSON NOT NULL,
 PRIMARY KEY(work_id,conversation_id,id),
 FOREIGN KEY(work_id,conversation_id) REFERENCES conversations(work_id,id),
 FOREIGN KEY(work_id,target_outline_version) REFERENCES outline_versions(work_id,version),
 CHECK(status IN ('WAITING','RESOLVED','INVALIDATED','CANCELLED'))
) ENGINE=InnoDB;
CREATE TABLE conversation_workflows (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 state_json JSON NOT NULL,
 updated_at DATETIME(6) NOT NULL,
 PRIMARY KEY(work_id,conversation_id),
 FOREIGN KEY(work_id,conversation_id) REFERENCES conversations(work_id,id)
) ENGINE=InnoDB;
