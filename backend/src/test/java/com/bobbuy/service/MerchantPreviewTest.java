package com.bobbuy.service;

import com.bobbuy.api.MerchantPreviewController;
import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.OrderLine;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.security.CustomerIdentityResolver;
import com.bobbuy.service.MerchantPreview.Request;
import com.bobbuy.service.MerchantProductLookup.Choice;
import com.bobbuy.service.MerchantProductLookup.Page;
import com.bobbuy.service.MerchantWorkScope.Scope;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MerchantPreviewTest {
    final UUID profile = UUID.randomUUID();
    final MerchantWorkScope scope = mock(MerchantWorkScope.class);
    final OrderHeaderRepository orders = mock(OrderHeaderRepository.class);
    final ChatAuthorizationService chat = mock(ChatAuthorizationService.class);
    final LlmGateway ai = mock(LlmGateway.class);
    final MerchantProductLookup lookup = mock(MerchantProductLookup.class);
    final JdbcClient db = JdbcClient.create(new DriverManagerDataSource(
        "jdbc:h2:mem:" + profile + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1"));
    final MerchantPreview service = new MerchantPreview(new MerchantPreviewSource(scope,orders,db,chat,
        new CustomerIdentityResolver()),lookup,ai,mock(MerchantOperations.class),mock(MerchantAmendments.class));
    final OrderHeader order = new OrderHeader("example", 3L, 7L);

    private Choice product(String id, String name, String unit) {
        return new Choice(id,Map.of("zh",name),id,null,Map.of(),null,null,unit,"JPY",null,null,null);
    }

    @BeforeEach void setup() {
        db.sql("create table bb_merchant_customer_profile(merchant_id bigint,id uuid,account_id bigint)").update();
        db.sql("insert into bb_merchant_customer_profile values(1,?,3)").param(profile).update();
        db.sql("""
            create table bb_chat_message(id bigint,order_id bigint,trip_id bigint,sender_id varchar,
              recipient_id varchar,type varchar,content varchar)
            """).update();
        when(scope.profile(profile)).thenReturn(new Scope(1,profile,null,null,null));
        when(scope.order(8)).thenReturn(new Scope(1,profile,8L,7L,null));
        when(orders.findById(8L)).thenReturn(Optional.of(order));
        ReflectionTestUtils.setField(order,"orderRevision",11L);
        order.setMerchantProfileId(profile);
        OrderLine line = new OrderLine("a","车厘子",null,2,500);
        line.setId(23L);
        line.setPurchasedQuantity(1);
        order.addLine(line);
        when(lookup.search(anyString(),eq(0),eq(8),eq("JPY"),isNull())).thenReturn(new Page(List.of(),0,false));
        var cherries = new Page(List.of(product("a","车厘子","盒")),1,false);
        when(lookup.search("车厘子",0,8,"JPY",null)).thenReturn(cherries);
        when(lookup.search("",0,8,"JPY","a")).thenReturn(cherries);
        when(lookup.search("苹果",0,8,"JPY",null)).thenReturn(new Page(List.of(product("b","苹果","盒")),1,false));
        when(lookup.search("椰子水",0,8,"JPY",null)).thenReturn(new Page(List.of(
            product("c","椰子水","箱"), product("d","椰子水","瓶")),2,false));
    }

    private MerchantPreview.Result amend(String text) {
        return service.preview(new Request(profile,7L,8L,text,null));
    }

    @Test void productNameIsNotARemovalCommand() {
        var milk = new OrderLine("milk","减脂牛奶",null,4,300);
        milk.setId(24L);
        order.addLine(milk);
        var page = new Page(List.of(product("milk","减脂牛奶","盒")),1,false);
        when(lookup.search("减脂牛奶",0,8,"JPY",null)).thenReturn(page);
        when(lookup.search("脂牛奶",0,8,"JPY",null)).thenReturn(page);
        var add = amend("减脂牛奶两盒").fragments().get(0);
        assertThat(add.query()).isEqualTo("减脂牛奶");
        assertThat(add.action()).isEqualTo("ADD");
        assertThat(add.changes().get(0).after()).isEqualTo(6);
        var remove = amend("减脂牛奶减两盒").fragments().get(0);
        assertThat(remove.query()).isEqualTo("减脂牛奶");
        assertThat(remove.action()).isEqualTo("REMOVE");
        assertThat(remove.changes().get(0).after()).isEqualTo(2);
        var unclear = amend("减脂牛奶再加减两盒").fragments().get(0);
        assertThat(unclear.review()).isEqualTo("INTENT");
        assertThat(unclear.changes()).isEmpty();
        assertThat(milk.getQuantity()).isEqualTo(4);
    }

    @Test void conflictingLiteralLabelNeedsReview() {
        when(lookup.search("苹果减",0,8,"JPY",null)).thenReturn(
            new Page(List.of(product("other","苹果减","盒")),1,false));
        var fragment = amend("苹果减两盒").fragments().get(0);
        assertThat(fragment.review()).isEqualTo("INTENT");
        assertThat(fragment.productId()).isNull();
        assertThat(fragment.changes()).isEmpty();
    }

    @Test void changesAgainstOriginal() {
        var result = amend("再加两盒，一共两盒，减一盒");
        assertThat(result.orderRevision()).isEqualTo(11);
        assertThat(result.fragments()).extracting(f -> f.changes().get(0).after()).containsExactly(4,2,1);
        assertThat(amend("改共一盒").fragments().get(0).changes()).containsExactly(
            new MerchantPreview.Change("a",23L,2,1,2,1,-1,0));
        assertThat(amend("车厘子换成苹果一盒").fragments().get(0).review()).isEqualTo("PURCHASED");
        assertThat(order.getLines().get(0).getQuantity()).isEqualTo(2);
    }

    @Test void noCartAndOffline() {
        String raw = "车厘子帮我拿两盒，椰子水也来一份。";
        when(ai.parseItems(raw)).thenThrow(new IllegalStateException());
        var req = new Request(profile,null,null,raw,null);
        var result = new MerchantPreviewController(service).preview(req).getData();
        assertThat(result.aiAvailable()).isFalse();
        assertThat(result.originals().get(0).text()).isEqualTo(raw);
        assertThat(result.fragments().get(0).productId()).isEqualTo("a");
        var second = result.fragments().get(1);
        assertThat(second.review()).isEqualTo("SPEC");
        assertThat(second.candidates()).hasSize(2);
        assertThat(second.productId()).isNull();
        assertThat(service.preview(req).fragments()).isEqualTo(result.fragments());
        verifyNoInteractions(orders);
    }

    @Test void noDefaultAndSwap() {
        when(orders.findByCustomerId(3L)).thenReturn(List.of(order,new OrderHeader("second",3L,7L)));
        var result = service.preview(new Request(profile,7L,null,"车厘子两盒，车厘子换成苹果一盒",null));
        assertThat(result.orderId()).isNull();
        assertThat(result.fragments().get(1).changes()).extracting(MerchantPreview.Change::after).containsExactly(0,1);
        verifyNoInteractions(orders);
    }

    @Test void orderedDistinctMessages() {
        db.sql("""
            insert into bb_chat_message values (9,8,null,'3',null,'TEXT','一共两盒'),
              (5,null,7,'3',null,'TEXT','车厘子两盒'), (6,null,null,'3','1','TEXT','再加两盒')
            """).update();
        var result = service.preview(new Request(profile,null,null,null,List.of(9L,5L,6L,6L)));
        assertThat(result.fragments()).extracting(f -> f.changes().get(0).after()).containsExactly(2,4,2);
        assertThat(result.fragments()).extracting(MerchantPreview.Fragment::fragmentId).doesNotHaveDuplicates();
        verify(chat).authorizePrivateAccess(null,"3","1");
        verify(chat).authorizeTripAccess(null,7L);
        verify(chat).authorizeOrderAccess(null,8L);
        verify(ai).parseItems("车厘子两盒\n再加两盒\n一共两盒");
    }

    @Test void rejectWrongScopeBeforeAi() {
        db.sql("""
            insert into bb_chat_message values (1,null,null,'3','2','TEXT','other merchant'),
              (2,null,7,'4',null,'TEXT','other customer'), (3,8,null,'3',null,'TEXT','other order')
            """).update();
        assertThatThrownBy(() -> service.preview(new Request(profile,9L,8L,"苹果两盒",null)))
            .isInstanceOf(ApiException.class);
        when(scope.order(8)).thenReturn(new Scope(2,profile,8L,7L,null));
        for (long id : List.of(1L,2L,3L))
            assertThatThrownBy(() -> service.preview(new Request(profile,null,null,null,List.of(id))))
                .isInstanceOf(ApiException.class);
        when(scope.order(8)).thenReturn(new Scope(1,UUID.randomUUID(),8L,7L,null));
        assertThatThrownBy(() -> amend("苹果两盒")).isInstanceOf(ApiException.class);
        verifyNoInteractions(ai,lookup);
    }

    @Test void modelCannotOverrideUnitOrQuantity() {
        when(ai.parseItems(anyString())).thenReturn(Optional.of(List.of(Map.of("name","苹果","quantity",90))));
        var result = amend("苹果两盒，苹果两箱");
        assertThat(result.fragments().get(0).quantity()).isEqualTo(2);
        assertThat(result.fragments().get(1).review()).isEqualTo("UNIT");
    }
}
