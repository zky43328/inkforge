ALTER TABLE operations DROP CHECK operations_chk_1,
 ADD CONSTRAINT ck_operations_status CHECK(status IN ('RUNNING','SUCCEEDED','FAILED','PARTIAL','INTERRUPTED')),
 ADD UNIQUE KEY uq_operation_kind(work_id,conversation_id,kind,id),
 ADD contract_version INT NOT NULL DEFAULT 1;
ALTER TABLE operation_keys ADD CONSTRAINT fk_key_kind FOREIGN KEY(work_id,conversation_id,kind,operation_id) REFERENCES operations(work_id,conversation_id,kind,id);
ALTER TABLE operation_sources ADD CONSTRAINT fk_source_kind FOREIGN KEY(work_id,conversation_id,kind,operation_id) REFERENCES operations(work_id,conversation_id,kind,id);
ALTER TABLE requirement_change_questions
 ADD status VARCHAR(24) NOT NULL DEFAULT 'WAITING',
 ADD expected_message_count INT NOT NULL DEFAULT 0,
 ADD target_outline_version INT NULL,
 ADD confirmed_requirement_version BIGINT NULL,
 ADD confirmed_source_message_index INT NULL,
 ADD CONSTRAINT fk_question_target FOREIGN KEY(work_id,target_outline_version) REFERENCES outline_versions(work_id,version),
 ADD CONSTRAINT fk_question_confirmation FOREIGN KEY(work_id,confirmed_requirement_version) REFERENCES requirement_snapshots(work_id,version),
 ADD CONSTRAINT fk_question_answer FOREIGN KEY(work_id,conversation_id,confirmed_source_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index),
 ADD CONSTRAINT ck_requirement_question_status CHECK(status IN ('WAITING','CONFIRMED','DECLINED','COMPLETED','INVALIDATED'));
UPDATE requirement_change_questions SET
 status=CASE WHEN closed=TRUE THEN CASE WHEN JSON_TYPE(JSON_EXTRACT(state_json,'$.confirmedInput'))='OBJECT' THEN 'COMPLETED' ELSE 'DECLINED' END
             WHEN JSON_TYPE(JSON_EXTRACT(state_json,'$.confirmedInput'))='OBJECT' THEN 'CONFIRMED' ELSE 'WAITING' END,
 expected_message_count=JSON_LENGTH(JSON_EXTRACT(state_json,'$.expectedHistory')),
 confirmed_requirement_version=CASE WHEN JSON_TYPE(JSON_EXTRACT(state_json,'$.confirmedInput'))='OBJECT' THEN CAST(JSON_UNQUOTE(JSON_EXTRACT(state_json,'$.confirmedInput.requirements.version')) AS SIGNED) ELSE NULL END,
 confirmed_source_message_index=CASE WHEN JSON_TYPE(JSON_EXTRACT(state_json,'$.confirmedInput'))='OBJECT' THEN CAST(JSON_UNQUOTE(JSON_EXTRACT(state_json,'$.confirmedSource')) AS SIGNED) ELSE NULL END;
ALTER TABLE outline_clarifications
 ADD requirement_version BIGINT NULL,
 ADD expected_message_count INT NOT NULL DEFAULT 0,
 ADD source_message_index INT NULL,
 ADD original_message_index INT NULL,
 ADD answer_message_index INT NULL,
 ADD CONSTRAINT fk_clarification_requirement FOREIGN KEY(work_id,requirement_version) REFERENCES requirement_snapshots(work_id,version),
 ADD CONSTRAINT fk_clarification_source FOREIGN KEY(work_id,conversation_id,source_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index),
 ADD CONSTRAINT fk_clarification_original FOREIGN KEY(work_id,conversation_id,original_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index),
 ADD CONSTRAINT fk_clarification_answer FOREIGN KEY(work_id,conversation_id,answer_message_index) REFERENCES conversation_messages(work_id,conversation_id,message_index);
UPDATE outline_clarifications SET requirement_version=CAST(JSON_UNQUOTE(JSON_EXTRACT(state_json,'$.requirementVersion')) AS SIGNED),
 expected_message_count=JSON_LENGTH(JSON_EXTRACT(state_json,'$.messages')),
 source_message_index=CAST(JSON_UNQUOTE(JSON_EXTRACT(state_json,'$.value.sourceMessageIndex')) AS SIGNED),
 original_message_index=CAST(JSON_UNQUOTE(JSON_EXTRACT(state_json,'$.value.originalMessageIndex')) AS SIGNED);
ALTER TABLE conversation_workflows
 ADD active_requirement_question_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 ADD active_outline_clarification_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 ADD continuation_question_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 ADD CONSTRAINT fk_workflow_requirement FOREIGN KEY(work_id,conversation_id,active_requirement_question_id) REFERENCES requirement_change_questions(work_id,conversation_id,id),
 ADD CONSTRAINT fk_workflow_clarification FOREIGN KEY(work_id,conversation_id,active_outline_clarification_id) REFERENCES outline_clarifications(work_id,conversation_id,id),
 ADD CONSTRAINT fk_workflow_continuation FOREIGN KEY(work_id,conversation_id,continuation_question_id) REFERENCES requirement_change_questions(work_id,conversation_id,id),
 ADD CONSTRAINT ck_workflow_wait CHECK((active_requirement_question_id IS NOT NULL)+(active_outline_clarification_id IS NOT NULL)+(continuation_question_id IS NOT NULL) <= 1);
