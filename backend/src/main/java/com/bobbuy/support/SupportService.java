package com.bobbuy.support;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.memory.MemoryService;
import com.bobbuy.memory.MemoryCoordinator;
import com.bobbuy.memory.PreferenceSanitizer;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.service.ChatRealtimePublisher;
import com.bobbuy.security.CustomerIdentityResolver;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Transactional support-inbox boundary. Message bodies are never put on STOMP. */
@Service
public class SupportService {
    private static final Logger log = LoggerFactory.getLogger(SupportService.class);
    private final JdbcTemplate db;
    private final CustomerIdentityResolver identities;
    private final OrderHeaderRepository orders;
    private final ChatRealtimePublisher realtime;
    private final MemoryService memories;
    private final MemoryCoordinator memoryCoordinator;
    private final PreferenceSanitizer sanitizer;

    public SupportService(JdbcTemplate db, CustomerIdentityResolver identities, OrderHeaderRepository orders,
                          ChatRealtimePublisher realtime, MemoryService memories, MemoryCoordinator memoryCoordinator,
                          PreferenceSanitizer sanitizer,
                          @org.springframework.beans.factory.annotation.Value("${bobbuy.mem0.write-batch-size:10}") int batchSize,
                          @org.springframework.beans.factory.annotation.Value("${bobbuy.mem0.write-batch-window-min:30}") int batchWindowMinutes) {
        this.db = db; this.identities = identities; this.orders = orders; this.realtime = realtime; this.memories = memories;
        this.memoryCoordinator=memoryCoordinator; this.sanitizer=sanitizer;
        this.batchSize=Math.max(1,batchSize); this.batchWindowMinutes=Math.max(1,batchWindowMinutes);
    }
    private final int batchSize;
    private final int batchWindowMinutes;

    @Transactional
    public Conversation mine(Authentication auth) {
        long buyer = requireBuyer(auth);
        db.update("insert into bb_support_conversation(buyer_id) values (?) on conflict (buyer_id) do nothing", buyer);
        return findByBuyer(buyer);
    }

    public List<Conversation> inbox(Authentication auth, String search) {
        requireSupport(auth);
        String q = search == null ? "" : search.strip();
        String like = "%" + q.replace("%", "\\%").replace("_", "\\_") + "%";
        return db.query("""
            select distinct c.id,c.buyer_id,c.status,c.last_message_at,c.buyer_unread,c.support_unread,
                   c.buyer_read_message_id,c.support_read_message_id
              from bb_support_conversation c join bb_user u on u.id=c.buyer_id
              left join bb_support_message m on m.conversation_id=c.id
              left join bb_order_header o on o.id=m.order_id
             where ?='' or lower(u.username) like lower(?) escape '\\' or cast(c.buyer_id as varchar) like ? escape '\\'
                or cast(o.id as varchar) like ? escape '\\' or lower(o.business_id) like lower(?) escape '\\'
             order by c.last_message_at desc,c.id desc
            """, this::conversation, q, like, like, like, like);
    }

    public ThreadView read(Authentication auth, long conversationId, Long afterId) {
        Conversation c = authorize(auth, conversationId);
        long cursor = afterId == null ? 0 : Math.max(0, afterId);
        List<Message> messages = db.query("""
            select m.id,m.conversation_id,m.sender_type,m.sender_id,m.content,m.order_id,m.created_at,
                   o.business_id,o.status,cast(o.total_amount as varchar),o.currency
              from bb_support_message m left join bb_order_header o on o.id=m.order_id
             where m.conversation_id=? and m.id>? order by m.id limit 101
            """, this::message, conversationId, cursor);
        boolean more = messages.size() > 100;
        if (more) messages = messages.subList(0, 100);
        return new ThreadView(c, List.copyOf(messages), more, messages.isEmpty() ? cursor : messages.get(messages.size()-1).id());
    }

    @Transactional
    public Message send(Authentication auth, long conversationId, Send request) {
        Conversation c = authorizeAndLock(auth, conversationId);
        boolean buyer = isBuyer(auth);
        String content = request == null || request.text() == null ? "" : request.text().strip();
        if (content.isEmpty() || content.length() > 4000) throw invalid();
        Long orderId = request.orderId();
        if (orderId != null && orders.findById(orderId).filter(o -> Objects.equals(o.getCustomerId(), c.buyerId())).isEmpty())
            throw new ApiException(ErrorCode.FORBIDDEN, "error.chat.forbidden");
        long id = db.queryForObject("""
            insert into bb_support_message(conversation_id,content,sender_type,sender_id,order_id)
            values (?,?,?,?,?) returning id
            """, Long.class, conversationId, content, buyer ? "BUYER" : "SUPPORT", actor(auth), orderId);
        db.update("update bb_support_conversation set last_message_at=now(),buyer_unread=buyer_unread+?,support_unread=support_unread+? where id=?",
            buyer ? 0 : 1, buyer ? 1 : 0, conversationId);
        appendOutbox(c, id);
        afterCommit("/topic/support/" + conversationId,
            Map.of("type", "MESSAGE_CREATED", "conversationId", conversationId, "messageId", id));
        return read(auth, conversationId, id - 1).messages().get(0);
    }

    @Transactional
    public Conversation markRead(Authentication auth, long conversationId, long throughId) {
        Conversation c = authorizeAndLock(auth, conversationId);
        Long max = db.queryForObject("select max(id) from bb_support_message where conversation_id=? and id<=?", Long.class, conversationId, throughId);
        boolean buyer = isBuyer(auth);
        Long lastRead = buyer ? c.buyerReadMessageId() : c.supportReadMessageId();
        if (max == null || (lastRead != null && max <= lastRead)) return c;
        if (buyer) db.update("update bb_support_conversation set buyer_read_message_id=greatest(coalesce(buyer_read_message_id,0),?),buyer_unread=(select count(*) from bb_support_message where conversation_id=? and sender_type='SUPPORT' and id>greatest(coalesce(buyer_read_message_id,0),?)) where id=?", max, conversationId, max, conversationId);
        else db.update("update bb_support_conversation set support_read_message_id=greatest(coalesce(support_read_message_id,0),?),support_unread=(select count(*) from bb_support_message where conversation_id=? and sender_type='BUYER' and id>greatest(coalesce(support_read_message_id,0),?)) where id=?", max, conversationId, max, conversationId);
        db.update("update bb_support_message set read_by_peer_at=coalesce(read_by_peer_at,now()) where conversation_id=? and id<=? and sender_type=?", conversationId, max, buyer ? "SUPPORT" : "BUYER");
        afterCommit("/topic/support/" + conversationId, Map.of("type","READ_UPDATED","conversationId",conversationId,"throughId",max));
        return find(conversationId);
    }

    public List<MemoryService.Fact> recall(Authentication auth, long conversationId, String query) {
        Conversation c = authorize(auth, conversationId);
        if (isBuyer(auth)) throw new ApiException(ErrorCode.FORBIDDEN, "error.chat.forbidden");
        if (memoryCoordinator.isDeleting(c.buyerId())) return List.of();
        String recentBuyerText = db.query("""
            select content from bb_support_message
             where conversation_id=? and sender_type='BUYER' order by id desc limit 1
            """, (row, number) -> row.getString(1), conversationId).stream().findFirst().orElse("");
        List<String> safeQuery = sanitizer.sanitize(List.of(recentBuyerText));
        return safeQuery.isEmpty() ? memories.list(c.buyerId()) : memories.search(c.buyerId(), safeQuery.get(0));
    }

    public boolean canSubscribe(Authentication auth, long conversationId) {
        try { authorize(auth, conversationId); return true; } catch (RuntimeException denied) { return false; }
    }

    private void appendOutbox(Conversation c, long messageId) {
        db.update("insert into bb_memory_user_control(buyer_id) values (?) on conflict (buyer_id) do nothing", c.buyerId());
        var pending = db.query("""
            select o.id,o.message_count from bb_memory_outbox o join bb_memory_user_control u on u.buyer_id=o.buyer_id
             where o.conversation_id=? and o.state='PENDING' and o.generation=u.generation and not u.writes_blocked
             order by o.id desc limit 1 for update
            """, (r,n) -> new long[]{r.getLong(1),r.getLong(2)}, c.id()).stream().findFirst();
        if (pending.isPresent() && pending.get()[1] < batchSize) {
            int count = (int)pending.get()[1] + 1;
            db.update("update bb_memory_outbox set through_message_id=?,message_count=?,due_at=case when ?>=? then now() else now()+make_interval(mins => ?) end where id=?", messageId,count,count,batchSize,batchWindowMinutes,pending.get()[0]);
            return;
        }
        db.update("""
            insert into bb_memory_outbox(conversation_id,buyer_id,generation,from_message_id,through_message_id,message_count,due_at,stable_batch_key)
            select ?,?,generation,?,?,1,now()+make_interval(mins => ?),concat('support-',?,'-',?,'-g',generation)
              from bb_memory_user_control where buyer_id=? and not writes_blocked
            """, c.id(),c.buyerId(),messageId,messageId,batchWindowMinutes,c.id(),messageId,c.buyerId());
    }

    private void afterCommit(String destination,Object event) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    realtime.publish(destination, event);
                } catch (RuntimeException failure) {
                    log.warn("Support notification could not be delivered after commit", failure);
                }
            }
        });
    }

    private Conversation authorize(Authentication auth, long id) {
        Conversation c = find(id);
        if (isBuyer(auth) ? actor(auth) != c.buyerId() : !isSupport(auth)) throw new ApiException(ErrorCode.FORBIDDEN,"error.chat.forbidden");
        return c;
    }
    private Conversation authorizeAndLock(Authentication auth,long id) { authorize(auth,id); db.queryForObject("select id from bb_support_conversation where id=? for update",Long.class,id); return find(id); }
    private Conversation findByBuyer(long buyer) { return db.queryForObject("select id,buyer_id,status,last_message_at,buyer_unread,support_unread,buyer_read_message_id,support_read_message_id from bb_support_conversation where buyer_id=?",this::conversation,buyer); }
    private Conversation find(long id) { List<Conversation> v=db.query("select id,buyer_id,status,last_message_at,buyer_unread,support_unread,buyer_read_message_id,support_read_message_id from bb_support_conversation where id=?",this::conversation,id); if(v.isEmpty())throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND,"error.chat.not_found"); return v.get(0); }
    private Conversation conversation(ResultSet r,int n)throws SQLException{return new Conversation(r.getLong(1),r.getLong(2),r.getString(3),r.getTimestamp(4).toInstant(),r.getInt(5),r.getInt(6),(Long)r.getObject(7),(Long)r.getObject(8));}
    private Message message(ResultSet r,int n)throws SQLException { Long order=(Long)r.getObject(6); OrderCard card=order==null?null:new OrderCard(order,r.getString(8),r.getString(9),r.getString(10),r.getString(11)); return new Message(r.getLong(1),r.getLong(2),r.getString(3),(Long)r.getObject(4),r.getString(5),card,r.getTimestamp(7).toInstant()); }
    private long requireBuyer(Authentication a){if(!isBuyer(a))throw new ApiException(ErrorCode.FORBIDDEN,"error.chat.forbidden");return actor(a);}
    private void requireSupport(Authentication a){if(!isSupport(a))throw new ApiException(ErrorCode.FORBIDDEN,"error.chat.forbidden");}
    private boolean isBuyer(Authentication a){return identities.isCustomer(a);}
    private boolean isSupport(Authentication a){return a!=null&&a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("ROLE_AGENT")||x.getAuthority().equals("ROLE_PLATFORM_ADMIN"));}
    private long actor(Authentication a){return identities.resolveCustomerId(a).orElseThrow(()->new ApiException(ErrorCode.UNAUTHORIZED,"error.auth.invalid_credentials"));}
    private ApiException invalid(){return new ApiException(ErrorCode.INVALID_REQUEST,"error.validation");}

    public record Conversation(long id,long buyerId,String status,Instant lastMessageAt,int buyerUnread,int supportUnread,Long buyerReadMessageId,Long supportReadMessageId){}
    public record OrderCard(long id,String businessId,String status,String totalAmount,String currency){}
    public record Message(long id,long conversationId,String senderType,Long senderId,String text,OrderCard order,Instant createdAt){}
    public record ThreadView(Conversation conversation,List<Message> messages,boolean hasMore,long cursor){}
    public record Send(String text,Long orderId){}
}
