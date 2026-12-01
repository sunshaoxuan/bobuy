package com.bobbuy.memory;

import java.util.ArrayList;import java.util.List;import java.util.concurrent.*;import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;import org.springframework.context.SmartLifecycle;import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.stereotype.Component;import org.springframework.transaction.support.TransactionTemplate;

/** Leases database work briefly; all Mem0 calls happen after the transaction and locks are released. */
@Component
public class MemoryOutboxWorker implements SmartLifecycle {
 private final JdbcTemplate db;private final TransactionTemplate tx;private final MemoryService memory;private final PreferenceSanitizer sanitizer;private final MemoryCoordinator coordinator;private final boolean enabled;
 private final AtomicBoolean running=new AtomicBoolean();private ScheduledExecutorService scheduler;private volatile long circuitUntil;
 public MemoryOutboxWorker(JdbcTemplate db,TransactionTemplate tx,MemoryService memory,PreferenceSanitizer sanitizer,MemoryCoordinator coordinator,@Value("${bobbuy.mem0.enabled:false}")boolean enabled){this.db=db;this.tx=tx;this.memory=memory;this.sanitizer=sanitizer;this.coordinator=coordinator;this.enabled=enabled;}
 public void runOnce(){if(!enabled||System.currentTimeMillis()<circuitUntil)return;for(long buyer:coordinator.deletions())processDelete(buyer);Job job=tx.execute(x->claim());if(job==null)return;try{List<Row> rows=db.query("select sender_type,content from bb_support_message where conversation_id=? and id between ? and ? order by id",(r,n)->new Row(r.getString(1),r.getString(2)),job.conversation,job.fromId,job.throughId);List<String>b=new ArrayList<>(),s=new ArrayList<>();for(Row r:rows)("BUYER".equals(r.sender)?b:s).add(r.text);List<String> safeBuyer=sanitizer.sanitize(b),safeSupport=sanitizer.sanitize(s);if(!safeBuyer.isEmpty()||!safeSupport.isEmpty())retry(()->memory.write(job.buyer,job.conversation,job.key,safeBuyer,safeSupport));tx.executeWithoutResult(x->db.update("update bb_memory_outbox set state='DONE',completed_at=now(),lease_until=null where id=? and state='LEASED'",job.id));}catch(Exception failure){circuitUntil=System.currentTimeMillis()+300_000;tx.executeWithoutResult(x->db.update("update bb_memory_outbox set state='RETRY',attempt_count=attempt_count+1,next_attempt_at=now()+make_interval(secs => least(3600,power(2,least(attempt_count,10))::int)),lease_until=null,last_error_code=? where id=?","MEM0_UNAVAILABLE",job.id));}}
 private Job claim(){List<Job> jobs=db.query("""
  select o.id,o.conversation_id,o.buyer_id,o.from_message_id,o.through_message_id,o.stable_batch_key from bb_memory_outbox o
  join bb_memory_user_control u on u.buyer_id=o.buyer_id and u.generation=o.generation and not u.writes_blocked
  where ((o.state in ('PENDING','RETRY') and o.next_attempt_at<=now() and o.due_at<=now()) or (o.state='LEASED' and o.lease_until<now()))
  order by o.id for update skip locked limit 1
  """,(r,n)->new Job(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4),r.getLong(5),r.getString(6)));if(jobs.isEmpty())return null;Job j=jobs.get(0);db.update("update bb_memory_outbox set state='LEASED',lease_until=now()+interval '2 minutes' where id=?",j.id);return j;}
 private void processDelete(long buyer){try{retry(()->memory.deleteUser(buyer));coordinator.finishDelete(buyer);}catch(Exception failure){coordinator.failDelete(buyer);circuitUntil=System.currentTimeMillis()+300_000;}}
 private void retry(Task task)throws Exception{Exception last=null;for(int i=0;i<3;i++){try{task.run();return;}catch(Exception e){last=e;if(i<2)Thread.sleep(100L*(1L<<i));}}throw last;}
 public void start(){if(!enabled||!running.compareAndSet(false,true))return;scheduler=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"memory-outbox");t.setDaemon(true);return t;});scheduler.scheduleWithFixedDelay(this::runOnce,1000,5000,TimeUnit.MILLISECONDS);}public void stop(){running.set(false);if(scheduler!=null)scheduler.shutdownNow();}public boolean isRunning(){return running.get();}public int getPhase(){return Integer.MAX_VALUE-50;}
 private interface Task{void run()throws Exception;}private record Job(long id,long conversation,long buyer,long fromId,long throughId,String key){}private record Row(String sender,String text){}
}
