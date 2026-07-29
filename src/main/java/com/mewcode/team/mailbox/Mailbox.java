package com.mewcode.team.mailbox;

import com.mewcode.team.Persistence;
import com.mewcode.team.filelock.FileLock;
import com.mewcode.security.SecureFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Atomic mailbox persistence usable by both in-process and pane-based members. */
public final class Mailbox {
    private final Path dir;
    public Mailbox(Path dir) throws IOException { this.dir=dir.toAbsolutePath(); SecureFiles.createPrivateDirectories(this.dir); }
    public void write(String agentId, Message message) throws IOException { try(AutoCloseable ignored=FileLock.acquire(lock(agentId))){ List<Message> messages=new ArrayList<>(readUnlocked(agentId)); messages.add(message.timestamp()==0?message.withTimestamp(Instant.now().toEpochMilli()):message); save(agentId,messages); } catch(IOException e){throw e;} catch(Exception e){throw new IOException(e);} }
    public List<Message> read(String agentId) throws IOException { try(AutoCloseable ignored=FileLock.acquire(lock(agentId))){ return readUnlocked(agentId); } catch(IOException e){throw e;} catch(Exception e){throw new IOException(e);} }
    public ReadUnreadResult readUnread(String agentId) throws IOException { List<Message> all=read(agentId), unread=new ArrayList<>(); List<Integer> indices=new ArrayList<>(); for(int i=0;i<all.size();i++)if(!all.get(i).read()){indices.add(i);unread.add(all.get(i));} return new ReadUnreadResult(indices,unread); }
    public void markRead(String agentId,List<Integer> indices)throws IOException { if(indices==null||indices.isEmpty())return;try(AutoCloseable ignored=FileLock.acquire(lock(agentId))){List<Message> all=new ArrayList<>(readUnlocked(agentId));for(Integer i:indices)if(i!=null&&i>=0&&i<all.size())all.set(i,all.get(i).withRead(true));save(agentId,all);}catch(IOException e){throw e;}catch(Exception e){throw new IOException(e);} }
    public Path directory(){return dir;}
    private List<Message> readUnlocked(String id)throws IOException{return Persistence.readJson(file(id),Box.class).map(Box::messages).orElse(List.of());}
    private void save(String id,List<Message> messages)throws IOException{Persistence.atomicWriteJson(file(id),new Box(List.copyOf(messages)));SecureFiles.hardenOwnerOnly(file(id));}
    private Path file(String id){return dir.resolve(id+".json");} private Path lock(String id){return dir.resolve(id+".lock");}
    public record Box(List<Message> messages){public Box{messages=messages==null?List.of():List.copyOf(messages);}}
}
