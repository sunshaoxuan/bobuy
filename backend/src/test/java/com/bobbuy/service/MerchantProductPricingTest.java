package com.bobbuy.service;

import com.bobbuy.model.*;
import com.bobbuy.repository.CurrencyRepository;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.bobbuy.service.MerchantMultiDrafts.*;

class MerchantProductPricingTest {
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    Line line(PriceMode mode,Pricing pricing,String reason){
        return new Line(UUID.randomUUID(),List.of(),"p","A",1,"100g",pricing,null,Match.MATCHED,mode,reason);
    }
    @Test void independentPilotsAndReadOnlyHistory(){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("agent-42",null,
                List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        var repo=mock(CurrencyRepository.class);
        var p=new Product();p.setMerchantId(42L);
        var old=new MerchantProductBasis(MerchantProductBasis.Mode.PIECE,"box",null,"JPY",1);
        p.setMerchantBasis(old);
        for(var policy:List.of(new MerchantProductPricing(repo,true,Set.of(),Set.of("42")),
                new MerchantProductPricing(repo,true,Set.of("99"),Set.of("42")),
                new MerchantProductPricing(repo,false,Set.of("42"),Set.of("42")))){
            assertThat(policy.options()).isEmpty();
            assertThat(policy.read(p)).isEqualTo(old);
            policy.apply(p,old);
            for(var changed:List.of(
                    new MerchantProductBasis(old.mode(),"bag",null,"JPY",1),
                    new MerchantProductBasis(old.mode(),"box",null,"USD",1),
                    new MerchantProductBasis(MerchantProductBasis.Mode.PER_100G,"box",null,"JPY",1),
                    new MerchantProductBasis(old.mode(),"box",BigDecimal.ONE,"JPY",1),
                    new MerchantProductBasis(old.mode(),"box",null,"JPY",0))){
                assertThatThrownBy(()->policy.apply(p,changed)).hasMessage("error.auth.forbidden");
            }
            assertThat(p.getMerchantBasis()).isSameAs(old);
            var empty=new Product();empty.setMerchantId(42L);
            assertThatThrownBy(()->policy.apply(empty,new MerchantProductBasis(old.mode(),"box",null,"JPY",0)))
                    .hasMessage("error.auth.forbidden");
            assertThat(empty.getMerchantBasis()).isNull();
        }
        p.setMerchantId(99L);
        assertThat(new MerchantProductPricing(repo,true,Set.of("42"),Set.of()).read(p)).isNull();
        assertThatThrownBy(()->new MerchantProductPricing(repo,true,Set.of("42"),Set.of()).apply(p,old))
                .hasMessage("error.auth.forbidden");
        verifyNoInteractions(repo);
        assertThat(new FieldLabelPilot(true,Set.of()).allowed(42)).isFalse();
        assertThat(new FieldLabelPilot(false,Set.of("42")).allowed(42)).isFalse();
    }
    @Test void gateAndBasis(){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("agent-42",null,
                List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        var repo=mock(CurrencyRepository.class);
        var yen=new CurrencyDefinition();yen.code="JPY";
        when(repo.findById("JPY")).thenReturn(Optional.of(yen));
        var p=new Product();p.setId("p");p.setMerchantId(42L);p.setOrderMethod(OrderMethod.PRE_ORDER);
        p.setSale(new ProductSale(BigDecimal.valueOf(500),"JPY","100g",null,null,1,42L,null,true));
        var policy=new MerchantProductPricing(repo,true,Set.of("42"),Set.of("42"));
        var gift=line(PriceMode.PER_100G,Pricing.GIFT,"sample");
        assertThat(policy.allows(42,p,gift)).isFalse();
        var mode=MerchantProductBasis.Mode.PER_100G;
        assertThatThrownBy(()->policy.apply(p,new MerchantProductBasis(mode,"box",null,"JPY",0))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->policy.apply(p,new MerchantProductBasis(mode,"100g",new BigDecimal("1.2"),"JPY",0))).isInstanceOf(RuntimeException.class);
        policy.apply(p,new MerchantProductBasis(mode,"100g",BigDecimal.valueOf(398),"JPY",0));
        assertThat(new MerchantProductPricing(repo,false,Set.of("42"),Set.of("42")).allows(42,p,gift)).isFalse();
        assertThat(new MerchantProductPricing(repo,true,Set.of("42"),Set.of()).allows(42,p,gift)).isFalse();
        assertThat(policy.allows(42,p,gift)).isTrue();
        assertThat(new MerchantProductPricing(repo,true,Set.of(),Set.of("42")).allows(42,p,gift)).isFalse();
        assertThat(policy.allows(42,p,line(PriceMode.PER_100G,Pricing.GIFT," "))).isFalse();
        assertThat(policy.allows(42,p,line(PriceMode.PIECE,Pricing.DEFAULT,null))).isFalse();
        assertThat(policy.allows(42,p,line(PriceMode.PER_100G,Pricing.PENDING,null))).isTrue();
        assertThat(policy.allows(99,p,gift)).isFalse();
        assertThat(p.getSale().amount()).isEqualByComparingTo("500");
    }
}
