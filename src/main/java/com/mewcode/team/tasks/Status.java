package com.mewcode.team.tasks;
import com.fasterxml.jackson.annotation.JsonCreator; import com.fasterxml.jackson.annotation.JsonValue;
public enum Status { PENDING("pending"),IN_PROGRESS("in_progress"),COMPLETED("completed"),BLOCKED("blocked"); private final String wire;Status(String wire){this.wire=wire;}@JsonValue public String wireValue(){return wire;}@JsonCreator public static Status fromWire(String v){for(Status s:values())if(s.wire.equalsIgnoreCase(v))return s;throw new IllegalArgumentException("未知任务状态: "+v);} }
