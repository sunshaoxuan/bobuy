package com.bobbuy.service;

import com.bobbuy.api.response.*;
import com.bobbuy.model.*;
import com.bobbuy.repository.CurrencyRepository;
import com.bobbuy.security.MerchantScope;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import static com.bobbuy.model.MerchantProductBasis.Mode.*;
import static com.bobbuy.service.MerchantMultiDrafts.*;

@Service
public class MerchantProductPricing {
    private final CurrencyRepository currencies;
    private final boolean enabled;
    private final Set<String> merchants;
    private final Set<String> giftMerchants;
    public MerchantProductPricing(CurrencyRepository currencies,
            @Value("${bobbuy.product-basis.enabled:false}") boolean enabled,
            @Value("${bobbuy.product-basis.merchants:}") Set<String> merchants,
            @Value("${bobbuy.product-basis.gift-merchants:}") Set<String> giftMerchants){
        this.currencies=currencies;
        this.enabled=enabled;
        this.merchants=Set.copyOf(merchants);
        this.giftMerchants=giftMerchants;
    }
    private boolean permitted(Long owner){
        return enabled && owner!=null && owner>0 && merchants.contains(owner.toString());
    }
    public Map<String,Integer> options(){
        if(!permitted(MerchantScope.current()))return Map.of();
        var result=new TreeMap<String,Integer>();
        currencies.findAll().forEach(c->result.put(c.code,c.fractionDigits));
        return result;
    }
    public MerchantProductBasis read(Product product){
        Long owner=MerchantScope.current();
        return owner!=null && owner.equals(product.getMerchantId())?product.getMerchantBasis():null;
    }
    static boolean basisMatches(MerchantProductBasis.Mode mode,String unit){
        if(mode==null || unit==null || unit.isBlank() || unit.length()>80 || !unit.equals(unit.strip()))return false;
        String u=java.text.Normalizer.normalize(unit,java.text.Normalizer.Form.NFKC)
                .replaceAll("\\s+","").toLowerCase(Locale.ROOT);
        if(mode==PER_100G)return Set.of("100g","100g当たり","每100克","每百克","100克","per100g").contains(u);
        return !u.matches(".*(kg|克|斤|グラム|キロ|[0-9]g|^g$).*");
    }
    static void requireSaleUnit(Product product,String unit){
        var basis=product.getMerchantBasis();
        if(basis!=null && !basis.unit().equals(unit.trim()))
            throw new ApiException(ErrorCode.INVALID_REQUEST,"pricing.invalid");
    }

    public void apply(Product p,MerchantProductBasis value){
        if(value==null)return;
        Long owner=MerchantScope.current();
        if(owner==null || !owner.equals(p.getMerchantId()))throw new ApiException(ErrorCode.FORBIDDEN,"error.auth.forbidden");
        var prior=p.getMerchantBasis();
        // Ordinary edits echo the read-only basis. JSON clients may drop trailing decimal zeros.
        if(prior!=null && prior.revision()==value.revision() && prior.mode()==value.mode()
                && Objects.equals(prior.unit(),value.unit()) && Objects.equals(prior.currency(),value.currency())
                && Objects.compare(prior.referenceCost(),value.referenceCost(),
                        Comparator.nullsFirst(BigDecimal::compareTo))==0)return;
        if(!permitted(owner))throw new ApiException(ErrorCode.FORBIDDEN,"error.auth.forbidden");
        long revision=prior==null?0:prior.revision();
        if(value.revision()!=revision)throw new ApiException(ErrorCode.INVALID_STATUS,"pricing.conflict");
        var cost=value.referenceCost();
        var sale=p.getSale();
        if(!basisMatches(value.mode(),value.unit()) || sale!=null && !value.unit().equals(sale.unit())
                || value.currency()==null || currencies.findById(value.currency()).filter(c->cost==null ||
                cost.signum()>0 && cost.compareTo(BigDecimal.valueOf(1_000_000_000))<=0
                && cost.stripTrailingZeros().scale()<=c.fractionDigits).isEmpty())
            throw new ApiException(ErrorCode.INVALID_REQUEST,"pricing.invalid");
        p.setMerchantBasis(new MerchantProductBasis(value.mode(),value.unit(),cost,value.currency(),revision+1));
    }
    void fromLabel(Product p,FieldLabelService.Facts f){
        if(!permitted(MerchantScope.current()) || p.getMerchantBasis()!=null)return;
        var mode="PER_100G".equals(f.basis())?PER_100G:"EACH".equals(f.basis())?PIECE:null;
        if(basisMatches(mode,f.unit()))apply(p,new MerchantProductBasis(mode,f.unit(),null,f.currency(),0));
    }
    @org.springframework.context.annotation.Bean
    MerchantDraftSubmission.PricingPermission productPricingPermission(){return this::allows;}

    boolean allows(long merchant,Product product,Line line){
        if(!permitted(merchant) || !Long.valueOf(merchant).equals(MerchantScope.current())
                || !Long.valueOf(merchant).equals(product.getMerchantId()) || product.isDeleted()
                || product.getOrderMethod()!=OrderMethod.PRE_ORDER || !MerchantProductLookup.enabled(product) || !product.getId().equals(line.productId()))return false;
        var basis=product.getMerchantBasis();
        var sale=product.getSale();
        if(basis==null || !basisMatches(basis.mode(),basis.unit()) || !basis.mode().name().equals(line.mode().name())
                || !basis.unit().equals(line.unit()) || sale==null || !basis.unit().equals(sale.unit())
                || !"JPY".equals(sale.currency()) || !sale.currency().equals(product.getCurrency()))return false;
        if(line.pricing()==Pricing.GIFT)return giftMerchants.contains(Long.toString(merchant))
                && line.unitPrice()==null && line.giftReason()!=null && !line.giftReason().isBlank() && line.giftReason().length()<=500;
        return line.pricing()!=null && line.giftReason()==null;
    }
}
