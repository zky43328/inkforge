package com.shinianjava.application.outline.proposal;

import com.shinianjava.application.outline.OutlineToolTrace;

public record OutlineProposalResponse(String operationId, String runId, String outcome, Basis basis,
        Receipt receipt, String message, String warning, OutlineToolTrace trace, Error error) {
    public record Basis(long requirementVersion, Integer targetOutlineVersion, int sourceMessageIndex) {}
    /** Historical commit fact; statusAtCommit is deliberately not the current manuscript status. */
    public record Receipt(String workId, int proposalVersion, String statusAtCommit, int sourceMessageIndex) {}
    public record Error(int status, String code, String stage, String message) {}
    public int httpStatus() { return error == null ? 200 : error.status(); }
    public OutlineProposalResponse forId(String id) {
        return new OutlineProposalResponse(id,runId,outcome,basis,receipt,message,warning,trace,error);
    }
    public static OutlineProposalResponse failure(String id, String runId, Basis basis,
                                                 int status, String code, String stage, OutlineToolTrace trace) {
        String message="OPERATION_NOT_FOUND".equals(code)
                ?"当前进程没有此操作记录；请核查已保存的大纲历史，不能据此认定未保存或自动重试"
                :"本次未提交待审大纲，请核查错误码和原操作结果";
        return new OutlineProposalResponse(id,runId,"FAILED",basis,null,message,null,trace,
                new Error(status,code,stage,message));
    }
}
