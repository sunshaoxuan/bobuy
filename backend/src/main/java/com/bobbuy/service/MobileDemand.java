package com.bobbuy.service;

import com.bobbuy.model.ProductVisibility;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantMultiDrafts.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class MobileDemand {
    public record Source(UUID draft, long revision, UUID profileId, String currency, UUID line,
                         List<Fragment> fragments, String spec, Integer quantity, String unit) {}
    public record Link(UUID draft, long revision, UUID line, UUID fragment, String productId, String priceToken) {}

    private final JdbcClient db;
    private final MerchantMultiDrafts drafts;
    private final ProductRepository products;
    private final FieldLabelListing listings;
    private final ProductSaleService sales;

    public MobileDemand(JdbcClient db, MerchantMultiDrafts drafts, ProductRepository products,
                        FieldLabelListing listings, ProductSaleService sales) {
        this.db=db;
        this.drafts=drafts;
        this.products=products;
        this.listings=listings;
        this.sales=sales;
    }

    Set<UUID> added(long owner,long trip) {
        return new HashSet<>(db.sql("""
            select a.id from bb_purchase_allocation a
            join bb_purchase_decision d on d.id=a.decision_id
            join bb_stock_unit u on u.id=a.stock_unit_id
            join bb_purchase_line l on l.id=u.purchase_line_id
            join bb_purchase_batch b on b.id=l.batch_id
            where d.merchant_id=? and b.merchant_id=? and b.trip_id=? and exists (
                select 1 from bb_stock_event e where e.stock_unit_id=a.stock_unit_id
                and e.allocation_id=a.id and e.action='ADD')
            """).params(owner,owner,trip).query(UUID.class).list());
    }

    List<Source> pending(long owner,long trip) {
        var result=new ArrayList<Source>();
        var ids=db.sql("""
            select id from bb_merchant_multi_draft where merchant_id=? and trip_id=? and state='DRAFT'
            order by updated_at desc,id
            """).params(owner,trip).query(UUID.class).list();
        for (var id:ids) {
            var d=drafts.get(id);
            var c=d.content();
            var used=new HashSet<UUID>();
            for (var line:c.lines()) {
                used.addAll(line.fragmentIds());
                if (line.productId()!=null) continue;
                var fragments=c.fragments().stream().filter(f->line.fragmentIds().contains(f.fragmentId())).toList();
                result.add(new Source(id,d.revision(),d.profileId(),c.currency(),line.draftLineId(),
                        fragments,line.spec(),line.quantity(),line.unit()));
            }
            for (var f:c.fragments()) if (!used.contains(f.fragmentId()))
                result.add(new Source(id,d.revision(),d.profileId(),c.currency(),null,List.of(f),null,null,null));
        }
        return result;
    }

    private static MerchantPurchases.Conflict changed() {
        return new MerchantPurchases.Conflict("DEMAND_CHANGED");
    }

    Receipt link(long owner,long trip,UUID key,Link input) {
        if (input.draft()==null || input.productId()==null || (input.line()==null)==(input.fragment()==null))
            throw changed();
        var d=drafts.get(input.draft());
        if (!Objects.equals(d.tripId(),trip) || d.state()!=State.DRAFT || d.revision()!=input.revision()) throw changed();
        var c=d.content();
        var p=products.findById(input.productId()).filter(x->!x.isDeleted() && Objects.equals(x.getMerchantId(),owner)
                && c.currency().equals(x.getCurrency())).orElseThrow(MobileDemand::changed);
        var sale=p.getSale();
        if (sale!=null && (!sale.enabled() || !c.currency().equals(sale.currency()))) throw changed();
        if (!MerchantProductLookup.enabled(p)) {
            if (p.getVisibilityStatus()!=ProductVisibility.DRAFTER_ONLY || input.priceToken()==null ||
                    listings.origin(owner,p.getId())==null) throw changed();
        }
        if (input.priceToken()!=null && sales.effectiveAt(p,sales.now())
                .filter(q->input.priceToken().equals(q.priceToken())).isEmpty()) throw changed();
        var basis=p.getMerchantBasis();
        var mode=basis==null ? null : PriceMode.valueOf(basis.mode().name());
        var specs=p.getCatalogData()==null ? null : p.getCatalogData().specification();
        var spec=specs==null ? null : specs.values().stream().filter(s->s!=null && !s.isBlank()).findFirst().orElse(null);
        var lines=new ArrayList<>(c.lines());
        if (input.line()!=null) {
            var old=lines.stream().filter(l->l.draftLineId().equals(input.line()) && l.productId()==null)
                    .findFirst().orElseThrow(MobileDemand::changed);
            var unit=sale==null ? old.unit() : sale.unit();
            if (old.pricing()==Pricing.MANUAL && (!unit.equals(old.unit()) || mode!=null && mode!=old.mode())) throw changed();
            lines.set(lines.indexOf(old),new Line(old.draftLineId(),old.fragmentIds(),p.getId(),
                    old.spec()==null ? spec : old.spec(),old.quantity(),unit,old.pricing(),old.unitPrice(),
                    Match.MATCHED,mode==null ? old.priceMode() : mode,old.giftReason()));
        } else {
            if (c.fragments().stream().noneMatch(f->f.fragmentId().equals(input.fragment()))
                    || lines.stream().anyMatch(l->l.fragmentIds().contains(input.fragment()))) throw changed();
            if (sale==null && basis==null) throw changed();
            lines.add(new Line(key,List.of(input.fragment()),p.getId(),spec,1,
                    sale!=null ? sale.unit() : basis.unit(),Pricing.PENDING,null,Match.MATCHED,mode,null));
        }
        return drafts.edit(key,d.draftId(),new Edit(d.revision(),new Content(c.source(),c.currency(),c.fragments(),lines)));
    }
}
