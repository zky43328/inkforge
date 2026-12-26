CREATE TABLE conversation_digests (
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 conversation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 from_index INT NOT NULL,
 through_index INT NOT NULL,
 source_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 prompt_version VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 model_name VARCHAR(200) NOT NULL,
 items_json JSON NOT NULL,
 created_at DATETIME(6) NOT NULL,
 PRIMARY KEY(work_id,conversation_id,from_index,through_index,prompt_version),
 FOREIGN KEY(work_id,conversation_id) REFERENCES conversations(work_id,id),
 CHECK(from_index>=0 AND through_index>from_index)
) ENGINE=InnoDB;
