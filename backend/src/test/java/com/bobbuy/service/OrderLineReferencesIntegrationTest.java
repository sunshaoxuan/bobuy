package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.repository.OrderHeaderRepository;
import java.time.LocalDate;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties="spring.datasource.url=jdbc:h2:mem:b2_ref;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OrderLineReferencesIntegrationTest {
    @Autowired OrderLineReferences refs;
    @Autowired OrderHeaderRepository orders;
    @Autowired OrderWriteCoordinator writers;
    @Autowired OrderReassignment moves;
    @Autowired MerchantTripCancellation cancellations;
    @Autowired BobbuyStore store;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient db;
    @Autowired DataSource dataSource;

    @BeforeAll void migrate() {
        db.sql("drop table bb_order_line_ref").update();
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V72__order_line_ref.sql"));
        migration.execute(dataSource);
        migration.execute(dataSource);
        assertThat(db.sql("select count(*) from bb_order_line_ref").query(Long.class).single()).isZero();
        new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V66__merchant_trip_order_workflows.sql"),
                new ClassPathResource("db/migration/V73__merchant_multi_draft.sql"),
                new ClassPathResource("db/migration/V74__draft_order_snapshot.sql")).execute(dataSource);
    }

    void login(long merchant) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "agent-" + merchant, null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @BeforeEach void authenticate() { login(1000); }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    Trip trip() {
        return store.createTrip(new Trip(null,1000L,"Ref",LocalDate.now().plusDays(1),TripStatus.PUBLISHED,null));
    }

    OrderHeader order() {
        var order = new OrderHeader(UUID.randomUUID().toString(), 1001L, trip().getId());
        order.addLine(new OrderLine("first","First",null,4,10));
        order.addLine(new OrderLine("second","Second",null,1,20));
        return store.upsertOrder(order);
    }

    Map<Long,String> mapping(OrderHeader order) {
        return Map.of(order.getLines().get(0).getId(),"a",order.getLines().get(1).getId(),"b");
    }

    void register(OrderHeader order, UUID draft) {
        tx.executeWithoutResult(t -> refs.registerDraft(order.getId(),draft,mapping(order)));
    }

    OrderLineReferences.Reference active(long id, long line) {
        return tx.execute(t -> refs.requireActive(id,line));
    }

    @Test void optInOwnershipReplayAndConstraints() {
        var order = order();
        long id = order.getId(), line = order.getLines().get(0).getId();
        var draft = UUID.randomUUID();
        assertThatThrownBy(() -> active(id,line)).hasMessageContaining("不一致");
        clear();
        assertThatThrownBy(() -> register(order,draft)).isInstanceOf(ApiException.class);
        login(1002);
        assertThatThrownBy(() -> register(order,draft)).isInstanceOf(ApiException.class);
        login(1000);
        register(order,draft);
        register(order,draft);
        assertThatThrownBy(() -> register(order,UUID.randomUUID())).hasMessageContaining("冲突");
        assertThat(active(id,line).draftId()).isEqualTo(draft);
        assertThatThrownBy(() -> store.deleteOrder(id)).hasMessageContaining("不可物理删除");
        assertThatThrownBy(() -> db.sql("insert into bb_order_line_ref select * from bb_order_line_ref where order_id=?")
                .param(id).update()).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.sql("insert into bb_order_line_ref(order_id,line_id,merchant_id,origin_order_id,origin_line_id) values (-1,1,1000,?,?)")
                .params(id,line).update()).isInstanceOf(DataIntegrityViolationException.class);
        login(1002);
        assertThatThrownBy(() -> active(id,line)).isInstanceOf(ApiException.class);
    }

    @Test void malformedJsonAndUnknownOwnerFailClosed() {
        var order = order();
        for (Long bad : Arrays.asList(null,order.getLines().get(0).getId())) {
            assertThatThrownBy(() -> tx.executeWithoutResult(t -> {
                var edited = writers.existing(order.getId());
                edited.getLines().get(1).setId(bad);
                orders.flush();
                refs.registerDraft(order.getId(),UUID.randomUUID(),mapping(order));
            })).hasMessageContaining(bad == null ? "缺少" : "重复");
        }
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> {
            writers.existing(order.getId()).setTripId(null);
            orders.flush();
            refs.registerDraft(order.getId(),UUID.randomUUID(),mapping(order));
        })).hasMessageContaining("customer_scope");
    }

    @Test void replacementAssignsIdsBeforeValidation() {
        var order = order();
        var draft = UUID.randomUUID();
        register(order,draft);
        long id = order.getId();
        var replacement = orders.findById(id).orElseThrow();
        replacement.setExpectedOrderRevision(replacement.getOrderRevision());
        var removed = replacement.getLines().remove(1);
        var added = new OrderLine("third","Third",null,1,20);
        replacement.addLine(added);
        assertThat(added.getId()).isNull();
        store.updateOrder(id,replacement).orElseThrow();

        var saved = orders.findById(id).orElseThrow();
        assertThat(saved.getLines()).hasSize(2);
        var first = saved.getLines().get(0);
        var third = saved.getLines().get(1);
        assertThat(third.getId()).isPositive().isNotEqualTo(removed.getId());
        assertThat(third.getHeaderId()).isEqualTo(id);
        var ref = active(id,third.getId());
        assertThat(ref.origin()).isEqualTo(new OrderLineRef.Key(id,third.getId()));
        assertThat(ref.draftId()).isNull();
        assertThat(active(id,first.getId()).draftId()).isEqualTo(draft);

        saved.setExpectedOrderRevision(saved.getOrderRevision());
        third.setId(first.getId());
        assertThatThrownBy(() -> store.updateOrder(id,saved)).hasMessageContaining("重复订单行 ID");
        third.setId(removed.getId());
        assertThatThrownBy(() -> store.updateOrder(id,saved)).hasMessageContaining("不可复用已停用行 ID");
        assertThat(active(id,ref.id().lineId())).isEqualTo(ref);
    }

    @Test void editsAndFailureRollBackTogether() {
        var order = order();
        long id = order.getId(), first = order.getLines().get(0).getId(), second = order.getLines().get(1).getId();
        var draft = UUID.randomUUID();
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> {
            refs.registerDraft(id,draft,mapping(order));
            var edited = writers.existing(id);
            edited.getLines().remove(1);
            store.saveTripLines(edited,null);
            orders.flush();
            throw new IllegalStateException("downstream");
        })).hasMessage("downstream");
        assertThat(orders.findById(id).orElseThrow().getLines()).hasSize(2);
        assertThatThrownBy(() -> active(id,first)).hasMessageContaining("不一致");
        register(order,draft);
        tx.executeWithoutResult(t -> {
            var edited = writers.existing(id);
            edited.getLines().get(0).setQuantity(3);
            edited.getLines().remove(1);
            store.saveTripLines(edited,new OrderLine("third","Third",null,1,10));
        });
        var changed = orders.findById(id).orElseThrow().getLines();
        assertThat(changed.get(0).getQuantity()).isEqualTo(3);
        assertThat(active(id,first).draftLineId()).isEqualTo("a");
        assertThat(active(id,changed.get(1).getId()).draftId()).isNull();
        assertThatThrownBy(() -> active(id,second)).hasMessageContaining("停用");
        assertThat(db.sql("select inactive from bb_order_line_ref where order_id=? and line_id=?")
                .params(id,second).query(Boolean.class).single()).isTrue();
    }

    @Test void cancellationFreezesAndDeactivates() {
        var order = order();
        var draft = UUID.randomUUID();
        register(order,draft);
        cancellations.cancel(order.getTripId(),"synthetic",MerchantTripCancellation.Action.CANCEL_ELIGIBLE);
        assertThatThrownBy(() -> register(order,draft)).hasMessageContaining("settlement_frozen");
        assertThat(db.sql("select count(*) from bb_order_line_ref where order_id=? and inactive")
                .param(order.getId()).query(Long.class).single()).isEqualTo(2);
    }

    @Test void allocationChecksOtherLinesToo() {
        var order = order();
        register(order,UUID.randomUUID());
        db.sql("update bb_order_line_ref set inactive=true where order_id=? and line_id=?")
                .params(order.getId(),order.getLines().get(1).getId()).update();
        assertThatThrownBy(() -> active(order.getId(),order.getLines().get(0).getId())).hasMessageContaining("不一致");
    }

    @Test void splitRetainsRootsAcrossTwoMoves() {
        var order = order();
        var draft = UUID.randomUUID();
        register(order,draft);
        long id = order.getId(), a = order.getLines().get(0).getId(), b = order.getLines().get(1).getId();
        var split = moves.move(id,trip().getId(),List.of(new OrderReassignment.LineMove(a,2),
                new OrderReassignment.LineMove(b,1)),false);
        var child = orders.findById(split.newOrderId()).orElseThrow();
        assertThat(active(id,a).origin()).isEqualTo(new OrderLineRef.Key(id,a));
        assertThatThrownBy(() -> active(id,b)).hasMessageContaining("停用");
        assertThat(active(child.getId(),child.getLines().get(1).getId()).origin()).isEqualTo(new OrderLineRef.Key(id,b));
        var again = moves.move(child.getId(),trip().getId(),
                List.of(new OrderReassignment.LineMove(child.getLines().get(0).getId(),1)),false);
        var grandchild = orders.findById(again.newOrderId()).orElseThrow();
        var ref = active(grandchild.getId(),grandchild.getLines().get(0).getId());
        assertThat(ref.origin()).isEqualTo(new OrderLineRef.Key(id,a));
        assertThat(ref.draftId()).isEqualTo(draft);
        assertThat(ref.draftLineId()).isEqualTo("a");
    }
}
