package com.shinianjava.application.outline.proposal;

public record OutlineProposalRequest(String operationId, Integer sourceMessageIndex, Integer targetOutlineVersion) {}
