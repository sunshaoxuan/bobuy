package com.bobbuy.service;

import com.bobbuy.model.*;
import com.bobbuy.repository.ProductPriceAdjustmentRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;
import static com.bobbuy.model.ProductPriceAdjustment.Status.*;
import static com.bobbuy.model.ProductPriceAdjustment.Type.*;
import static com.bobbuy.service.FieldLabelService.*;

/** Called under the same merchant lock as ProductPricingService, before loading product or documents. */
@Component
class FieldLabelPricing {
    private static final ZoneId TOKYO=ZoneId.of("Asia/Tokyo");
    private final ProductPhotoIntakeService intake;
    private final ProductPriceAdjustmentRepository documents;
    private final ProductPricingService pricing;
    private final ProductSaleService sales;
    private final FieldLabelListing listings;

    FieldLabelPricing(ProductPhotoIntakeService intake,ProductPriceAdjustmentRepository documents,
                      ProductPricingService pricing,ProductSaleService sales,FieldLabelListing listings){
        this.listings=listings;
        this.intake=intake;this.documents=documents;this.pricing=pricing;this.sales=sales;
    }

    private static boolean same(BigDecimal a,BigDecimal b){return a!=null && b!=null && a.compareTo(b)==0;}
    private static boolean yen(BigDecimal n){
        return n!=null && n.signum()>0 && n.compareTo(BigDecimal.valueOf(1000000000))<=0 && n.stripTrailingZeros().scale()<=0;
    }
    static boolean unitMatches(Facts f){
        if(f.unit()==null || f.unit().isBlank() || f.basis()==null)return false;
        return switch(f.basis()){
            case "PER_100G" -> Set.of("100g","100g当たり","每100克","每百克").contains(f.unit());
            case "PER_KG" -> Set.of("kg","1kg","1kg当たり","每公斤").contains(f.unit());
            case "EACH" -> f.netGrams()==null && f.packageTotal()==null &&
                    !f.unit().toLowerCase(Locale.ROOT).matches(".*([0-9] *g|kg|克|斤|グラム|キロ).*")
                    && !Set.of("100g","100g当たり","每100克","每百克","kg","1kg","1kg当たり","每公斤").contains(f.unit());
            default -> false;
        };
    }
    private static boolean matches(Product p,Capture c,Facts f){
        var data=p.getCatalogData();
        return (c.productId()==null || c.productId().equals(p.getId()) && c.productVersion().equals(p.getRecordVersion()))
                && p.getOrderMethod()==OrderMethod.PRE_ORDER
                && f.packaging()!=null && !f.packaging().isBlank() && f.packaging().equals(data.packaging())
                && f.specification()!=null && !f.specification().isBlank() && data.specification()!=null
                && data.specification().containsValue(f.specification());
    }

    private Optional<ProductSaleService.Quote> quote(Product product,Instant at){
        return product.getVisibilityStatus()==ProductVisibility.PUBLIC
                ? sales.quoteAt(product,at) : sales.effectiveAt(product,at);
    }

    Result apply(UUID op,Capture c,Facts f){
        Instant now=sales.now();
        if(!CostcoNumberOnboardingService.isItemNumber(f.itemNumber())
                || c.expectedItem()!=null && !c.expectedItem().equals(f.itemNumber()))return pending("ITEM");
        var p=intake.lockLabelProduct(c.supplierId(),c.market(),f.itemNumber()).orElse(null);
        if(p==null)return pending(c.productId()==null?"NEEDS_LISTING":"ITEM");
        var binding=listings.find(p.getMerchantId(),op);
        if(!matches(p,c,f) || binding!=null && !binding.productId().equals(p.getId()))return pending("PRODUCT_OR_VERSION");
        boolean procurement=p.getVisibilityStatus()==ProductVisibility.DRAFTER_ONLY;
        if(procurement){
            var source=listings.origin(p.getMerchantId(),p.getId());
            if(source==null || !source.unit().equals(f.unit())
                    || !f.specification().equals(p.getCatalogData().specification().get("ja-JP"))
                    || p.getSale()==null && source.version()!=p.getRecordVersion())return pending("PRODUCT_OR_VERSION");
        }else if(p.getVisibilityStatus()!=ProductVisibility.PUBLIC)return pending("PRODUCT_OR_VERSION");
        if(!"JPY".equals(f.currency()) || !"INCLUDED".equals(f.tax()) || !"ALL".equals(f.scope())
                || !"NONE".equals(f.conditions()))return pending("CONDITIONS");
        var master=p.getMerchantBasis();
        if(master!=null && (!master.unit().equals(f.unit())
                || !(master.mode()==MerchantProductBasis.Mode.PIECE?"EACH":"PER_100G").equals(f.basis())))
            return pending("UNIT");
        var sale=p.getSale();
        if(!unitMatches(f) || c.expectedUnit()!=null && !c.expectedUnit().equals(f.unit())
                || sale!=null && (!f.unit().equals(sale.unit()) || !"JPY".equals(sale.currency()))
                || sale==null && (!procurement && (c.productId()==null || c.expectedUnit()==null) || p.getBasePrice()>0
                    || !"JPY".equals(p.getCurrency())))return pending("UNIT");
        if(!yen(f.regular()))return pending("REGULAR");
        boolean promo="PROMOTION".equals(f.kind());
        BigDecimal offer=f.offer();
        Instant start=null,end=null;
        if(promo){
            if(f.from()==null || f.through()==null || f.through().isBefore(f.from())
                    || f.through().getYear()>9999 || f.from().getYear()<2000)return pending("DATES");
            start=f.from().atStartOfDay(TOKYO).toInstant();
            end=f.through().plusDays(1).atStartOfDay(TOKYO).toInstant();
            if(!end.isAfter(now) || sale!=null && sale.validThrough()!=null && sale.validThrough().isBefore(f.through()))
                return pending("DATES");
            if(f.reduction()!=null){
                if(!yen(f.reduction()))return pending("REDUCTION");
                var computed=f.regular().subtract(f.reduction());
                if(offer!=null && !same(computed,offer))return pending("REDUCTION");
                offer=computed;
            }
            if(!yen(offer) || offer.compareTo(f.regular())>=0)return pending("OFFER");
        }else if(!"REGULAR".equals(f.kind()) || offer!=null || f.reduction()!=null || f.from()!=null || f.through()!=null)
            return pending("PROMOTION");
        if(f.packageTotal()!=null || f.netGrams()!=null){
            if(!yen(f.packageTotal()) || f.netGrams()==null || f.netGrams().signum()<=0)return pending("PACKAGE");
            var amount=promo && !c.observedAt().isBefore(start) && c.observedAt().isBefore(end)?offer:f.regular();
            var grams=BigDecimal.valueOf("PER_100G".equals(f.basis())?100:1000);
            if(!same(amount.multiply(f.netGrams()),f.packageTotal().multiply(grams)))return pending("PACKAGE");
        }

        var current=quote(p,now).orElse(null);
        if(sale!=null && current==null)return pending("UNAVAILABLE");
        boolean change=current==null || !same(current.regularAmount(),f.regular());
        String id=p.getId();
        ProductPriceAdjustment match=null;
        boolean late=c.observedAt().isBefore(now.minus(Duration.ofDays(1)))
                || sale!=null && sale.reviewedAt()!=null && sale.reviewedAt().isAfter(c.observedAt())
                || !(procurement && sale==null) && p.getUpdatedAt()!=null && p.getUpdatedAt().atZone(ZoneId.systemDefault()).toInstant().isAfter(c.observedAt());
        for(var d:documents.findByProductIdOrderByCreatedAtDescIdDesc(id)){
            if(!p.getMerchantId().equals(d.merchantId) || !"STOREFRONT".equals(d.channel))continue;
            var line=d.line(id);
            if(!"JPY".equals(d.currency) || !f.unit().equals(line.unit))continue;
            if(d.updatedAt.isAfter(c.observedAt()) || d.status==APPROVED && d.startsAt!=null
                    && d.startsAt.isAfter(c.observedAt()) && !d.startsAt.isAfter(now))late=true;
            if(d.status==CANCELLED || d.endsAt!=null && !now.isBefore(d.endsAt))continue;
            if(d.type==PERMANENT){
                if(d.status==DRAFT || d.startsAt==null || change && d.startsAt.equals(now))return pending("REGULAR_CONFLICT");
                if(d.startsAt.isAfter(now) && promo && d.startsAt.isBefore(end) && !same(line.amount,f.regular()))
                    return pending("REGULAR_CONFLICT");
                continue;
            }
            if(d.startsAt==null || d.endsAt==null)return pending("DATES");
            if(!promo || !d.startsAt.isBefore(end) || !start.isBefore(d.endsAt)){
                if(change || !promo && !now.isBefore(d.startsAt))return pending("OVERLAP");
                continue;
            }
            if(match!=null || d.type!=PROMOTION || !start.equals(d.startsAt) || !end.equals(d.endsAt)
                    || !same(line.amount,offer) || !same(line.beforeAmount,f.regular())
                    || Boolean.TRUE.equals(d.evidence.get("reviewRequired"))
                    || d.evidence.get("conditions")!=null && !"NONE".equals(d.evidence.get("conditions"))
                    || d.status==DRAFT && (d.lines.size()!=1 || line.referenceItemId!=null))return pending("OVERLAP");
            match=d;
        }
        if(match!=null && change)return pending("REGULAR_CONFLICT");
        if(late && (change || promo && (match==null || match.status==DRAFT)))return pending("LATE");

        String reason="Field label "+op;
        if(change){
            pricing.regular(id,new ProductPricingService.Regular(f.regular(),"JPY",f.unit(),
                    sale==null?null:sale.validFrom(),sale==null?null:sale.validThrough(),
                    sale==null?0:sale.revision(),sale!=null,true,true,reason));
        }
        if(promo){
            if(match==null){
                var line=new ProductPricingService.LineInput(id,offer,f.unit(),f.regular());
                match=pricing.saveDocument(null,new ProductPricingService.DocumentInput("STOREFRONT","JPY",
                        PROMOTION,start,end,reason,List.of(line),0)).value();
            }
            if(match.status==DRAFT){
                // act re-locks the owner and checks the draft version. Keep the draft clean until then.
                pricing.act(match.id,new ProductPricingService.Action(match.version,true,reason),true);
                match.evidence.put("fieldLabel",op.toString());
                match.evidence.put("conditions","NONE");
                documents.flush();
            }
        }

        var at=sales.now();
        var actual=quote(p,at).orElseThrow(IllegalStateException::new);
        var scheduled=promo?quote(p,start.isAfter(at)?start:at).orElseThrow(IllegalStateException::new):null;
        if(!same(actual.regularAmount(),f.regular()) || !actual.unit().equals(f.unit()) || !"JPY".equals(actual.currency())
                || !promo && !same(actual.amount(),f.regular())
                || promo && (!same(scheduled.amount(),offer) || !same(scheduled.regularAmount(),f.regular())
                    || !match.id.equals(scheduled.adjustmentId()) || !start.equals(scheduled.validFrom())
                    || !end.equals(scheduled.priceChange().endsAt())))throw new IllegalStateException("label.readback");
        listings.bind(p.getMerchantId(),op,p,f.unit(),false);
        return new Result("READY",id,p.getRecordVersion(),promo?match.id:actual.adjustmentId(),actual,scheduled);
    }
}
