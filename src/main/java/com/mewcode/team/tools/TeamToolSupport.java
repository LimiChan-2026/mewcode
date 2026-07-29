package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.tool.ToolResult;
import java.util.Map;

final class TeamToolSupport {
    static final ObjectMapper JSON = new ObjectMapper();
    private TeamToolSupport() { }
    static String text(Map<String,Object> args,String name){Object x=args.get(name);return x==null?"":String.valueOf(x).trim();}
    static boolean flag(Map<String,Object> args,String name){Object x=args.get(name);return x instanceof Boolean b?b:x!=null&&Boolean.parseBoolean(String.valueOf(x));}
    static Team team(TeamManager manager,Map<String,Object> args){String name=text(args,"teamName");return (name.isBlank()?manager.active():manager.get(name)).orElseThrow(()->new IllegalArgumentException("未找到可用 Team"));}
    static ToolResult json(Object value){try{return ToolResult.ok(JSON.writeValueAsString(value));}catch(Exception e){return ToolResult.error(e.getMessage());}}
    static Map<String,Object> str(String name,String description){return Map.of("type","string","description",description);}
}
