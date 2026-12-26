package com.shinianjava.agent.harness;

import com.shinianjava.runtime.tool.ToolRunTrace;

public class ToolRunFailure extends RuntimeException {
    private final int status;
    private final String code, stage;
    private final ToolRunTrace trace;
    public ToolRunFailure(int status,String code,String stage) {this(status,code,stage,null);}
    private ToolRunFailure(int status,String code,String stage,ToolRunTrace trace) {
        super("只读问答未完成，请根据错误码检查依据或重新发起请求");
        this.status=status;this.code=code;this.stage=stage;this.trace=trace;
    }
    public int status(){return status;}
    public String code(){return code;}
    public String stage(){return stage;}
    public ToolRunTrace trace(){return trace;}
    public ToolRunFailure withTrace(ToolRunTrace value){return new ToolRunFailure(status,code,stage,value);}
}
