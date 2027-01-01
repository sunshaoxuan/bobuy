package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.repository.ProductRepository;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MerchantProductLookupTest {
    private final ProductRepository products = mock(ProductRepository.class);
    private final MerchantProductLookup lookup = new MerchantProductLookup(products,mock(ProductSaleService.class));

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void fullScopeBeforePaging() {
        assertThatThrownBy(() -> lookup.search("",0,24,null,null)).isInstanceOf(ApiException.class);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("agent-7","", "ROLE_AGENT"));
        List<Product> rows = new ArrayList<>();
        for (int i=0;i<330;i++) {
            var p = new Product();
            p.setId("p"+i);
            p.setMerchantId(7L);
            p.setName(Map.of("zh-CN",i>=328 ? "牛肉" : "商品"));
            p.setItemNumber(String.valueOf(20000+i));
            rows.add(p);
        }
        rows.get(328).setItemNumber("98109");
        rows.get(329).setItemNumber("1495250");
        rows.get(327).setItemNumber("981090");
        rows.get(328).setAttributes(Map.of("aliases","牛肋条"));
        rows.get(328).setCatalogData(new ProductCatalogData(Map.of("ja-JP","2 KG"),null,"袋",List.of(),null,null,null,null));
        rows.get(1).setCartEnabled(false);
        rows.get(2).setCurrency("USD");
        var foreign = new Product();
        foreign.setMerchantId(8L);
        rows.add(foreign);
        when(products.findByMerchantId(7L)).thenReturn(rows);
        when(products.findById("foreign")).thenReturn(Optional.of(foreign));
        assertThat(lookup.search("",0,24,null,"foreign").items()).isEmpty();
        assertThat(lookup.search("９８１０９",0,1,null,null).items().get(0).id()).isEqualTo("p328");
        assertThat(lookup.search("98109",1,1,null,null).items().get(0).id()).isEqualTo("p327");
        assertThat(lookup.search("1495250",0,24,null,null).items().get(0).id()).isEqualTo("p329");
        assertThat(lookup.search("牛肋条 2kg 袋",0,24,null,null).total()).isOne();
        assertThat(lookup.search("牛肉",0,24,null,null).items()).extracting("number").containsExactly("1495250","98109");
        var tail = lookup.search("",13,24,null,null);
        assertThat(tail.total()).isEqualTo(330);
        assertThat(tail.items()).hasSize(18);
        assertThat(tail.hasNext()).isFalse();
        assertThat(lookup.search("",0,24,"JPY",null).items()).extracting("reason").contains("disabled","currency");
        assertThat(lookup.search("",Integer.MAX_VALUE,24,null,null).items()).isEmpty();
    }
}
