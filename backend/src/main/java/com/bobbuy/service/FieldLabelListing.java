package com.bobbuy.service;

import com.bobbuy.model.*;
import com.bobbuy.repository.ProductRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.bobbuy.service.FieldLabelService.*;

@Service
public class FieldLabelListing {
    public record Details(String itemNumber,String packaging,String unit,String categoryNodeId,
                          StorageCondition storageCondition,Map<String,String> names,
                          Map<String,String> specifications,Map<String,String> descriptions) {}
    public record Binding(String productId,long version,boolean createdHere,String unit,String imageState,
                          OfficialImageCandidateFinder.Candidate candidate) {}
    @org.springframework.beans.factory.annotation.Autowired private MerchantProductPricing basis;
    private final JdbcTemplate db;
    private final ProductPhotoIntakeService intake;
    private final ProductRepository products;
    private final ManualProductCreationService creation;
    private final CostcoPinnedStageReviewer reviewer;
    private final ObjectMapper json;

    public FieldLabelListing(JdbcTemplate db,ProductPhotoIntakeService intake,ProductRepository products,
                             ManualProductCreationService creation,CostcoPinnedStageReviewer reviewer,ObjectMapper json){
        this.db=db;this.intake=intake;this.products=products;this.creation=creation;this.reviewer=reviewer;this.json=json;
    }

    String categories() throws java.io.IOException {
        return json.writeValueAsString(reviewer.archiveCategoryOptions());
    }

    private OfficialImageCandidateFinder.Candidate candidate(String value){
        if(value==null)return null;
        try{return json.readValue(value,OfficialImageCandidateFinder.Candidate.class);}
        catch(java.io.IOException e){throw new IllegalStateException(e);}
    }

    Binding find(long owner,UUID op){
        return db.query("select * from bb_field_label_listing where merchant_id=? and operation_id=?",
                (r,n)->new Binding(r.getString("product_id"),r.getLong("product_version"),r.getBoolean("created_here"),
                        r.getString("sale_unit"),r.getString("image_state"),candidate(r.getString("candidate"))),
                owner,op.toString()).stream().findFirst().orElse(null);
    }

    Binding origin(long owner,String product){
        var rows=db.queryForList("select operation_id from bb_field_label_listing where merchant_id=? and product_id=? and created_here",
                String.class,owner,product);
        return rows.size()==1?find(owner,UUID.fromString(rows.get(0))):null;
    }

    private boolean complete(Facts f,Details d){
        return d!=null && f.itemNumber().equals(d.itemNumber()) && f.packaging()!=null && !f.packaging().isBlank()
                && f.packaging().equals(d.packaging()) && f.unit().equals(d.unit()) && d.storageCondition()!=null
                && PhotoQuickPublishService.complete(d.names()) && PhotoQuickPublishService.complete(d.specifications())
                && PhotoQuickPublishService.complete(d.descriptions()) && d.specifications().get("ja-JP").equals(f.specification())
                && d.categoryNodeId()!=null && reviewer.archiveCategoryOptions().containsKey(d.categoryNodeId());
    }

    // Commit identity and origin together. A later failed quote must never cause another creation.
    @Transactional
    public void prepare(UUID op,Capture c,Facts f,Details details){
        if(c.productId()!=null || !CostcoNumberOnboardingService.isItemNumber(f.itemNumber())
                || c.expectedItem()!=null && !c.expectedItem().equals(f.itemNumber())
                || !"ALL".equals(f.scope()) || !"JPY".equals(f.currency()) || !FieldLabelPricing.unitMatches(f)
                || f.unit().length()>80 || c.expectedUnit()!=null && !c.expectedUnit().equals(f.unit()))return;
        long owner=intake.lockPhotoOwner(c.supplierId());
        if(find(owner,op)!=null || intake.lockLabelProduct(c.supplierId(),c.market(),f.itemNumber()).isPresent())return;
        if(!complete(f,details))return;
        // Do not reuse a client-controlled manual creation key.
        var input=new ManualProductCreationService.Input(UUID.randomUUID(),details.names(),details.descriptions(),
                details.specifications(),f.itemNumber(),null,details.categoryNodeId(),null,Map.of(),Map.of(),List.of(),
                details.storageCondition(),OrderMethod.PRE_ORDER,List.of());
        var created=creation.createPhoto(input,c.supplierId(),c.market());
        var data=created.getCatalogData();
        created.setCatalogData(new ProductCatalogData(data.specification(),null,f.packaging(),List.of(details.categoryNodeId()),
                c.supplierId(),null,null,null));
        basis.fromLabel(created,f);
        products.saveAndFlush(created);
        var stored=intake.lockLabelProduct(c.supplierId(),c.market(),f.itemNumber()).orElseThrow();
        if(!created.getId().equals(stored.getId()) || stored.getVisibilityStatus()!=ProductVisibility.DRAFTER_ONLY
                || !f.specification().equals(stored.getCatalogData().specification().get("ja-JP")))
            throw new IllegalStateException("listing.readback");
        bind(owner,op,stored,f.unit(),true);
    }

    void bind(long owner,UUID op,Product product,String unit,boolean created){
        if(find(owner,op)!=null)return;
        db.update("""
                insert into bb_field_label_listing(merchant_id,operation_id,product_id,product_version,
                    created_here,sale_unit,image_state) values(?,?,?,?,?,?,?)
                """,owner,op.toString(),product.getId(),product.getRecordVersion(),created,unit,
                hasImage(product)?"EXISTING":"PENDING");
    }

    static boolean hasImage(Product product){
        return product.getDefaultImageSourceUrl()!=null && !product.getDefaultImageSourceUrl().isBlank()
                || product.getMediaGallery().stream().anyMatch(m->m.getType()==MediaType.IMAGE);
    }
}
