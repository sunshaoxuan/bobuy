package com.bobbuy.service;
import com.bobbuy.model.*;
import com.bobbuy.repository.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Browsing is independent of sale readiness and trip availability. No private/draft expansion. */
@Service
public class PublicProductCatalogService {
    @org.springframework.beans.factory.annotation.Autowired private RegionalShelfService regions;
 private final ProductRatingService ratings;private final ProductRepository products;private final RecommendationPostRepository posts;private final RecommendationItemRepository items;
 private final RecommendationTaxonomyService taxonomy;private final ReferenceQuoteService quotes;private final CategoryRepository categories;
 public PublicProductCatalogService(ProductRepository p,RecommendationPostRepository r,RecommendationItemRepository i,RecommendationTaxonomyService t,ReferenceQuoteService q,CategoryRepository c){this(p,r,i,t,q,c,null);} public PublicProductCatalogService(ProductRepository p,RecommendationPostRepository r,RecommendationItemRepository i,RecommendationTaxonomyService t,ReferenceQuoteService q,CategoryRepository c,ProductRatingService rating){this(p,r,i,t,q,c,rating,null,null);}
 private final ProductCategoryPathResolver categoryPaths;private final CategoryTreeNodeRepository categoryNodes;
 @org.springframework.beans.factory.annotation.Autowired public PublicProductCatalogService(ProductRepository p,RecommendationPostRepository r,RecommendationItemRepository i,RecommendationTaxonomyService t,ReferenceQuoteService q,CategoryRepository c,ProductRatingService rating,ProductCategoryPathResolver paths,CategoryTreeNodeRepository nodes){ratings=rating;products=p;posts=r;items=i;taxonomy=t;quotes=q;categories=c;categoryPaths=paths;categoryNodes=nodes;}
 public record Offer(Long postId,RecommendationItem facts){}
 public record Entry(String productId,Long merchantId,Map<String,String> name,Map<String,String> description,String brand,String itemNumber,Map<String,String> specification,String model,String packaging,List<RecommendationItem.Picture> gallery,List<RecommendationItem.Label> categories,List<Offer> referenceOffers,boolean reviewedMaster,java.math.BigDecimal rating,Map<String,String> introduction,List<ReferenceQuoteService.CurrentPrice> referencePrices,boolean cartEnabled,boolean rapidListingImagePending){
  public Entry(String productId,Long merchantId,Map<String,String> name,Map<String,String> description,String brand,String itemNumber,Map<String,String> specification,String model,String packaging,List<RecommendationItem.Picture> gallery,List<RecommendationItem.Label> categories,List<Offer> referenceOffers,boolean reviewedMaster){this(productId,merchantId,name,description,brand,itemNumber,specification,model,packaging,gallery,categories,referenceOffers,reviewedMaster,null,Map.of(),List.of(),false,false);}
  public Entry(String productId,Long merchantId,Map<String,String> name,Map<String,String> description,String brand,String itemNumber,Map<String,String> specification,String model,String packaging,List<RecommendationItem.Picture> gallery,List<RecommendationItem.Label> categories,List<Offer> referenceOffers,boolean reviewedMaster,java.math.BigDecimal rating,Map<String,String> introduction){this(productId,merchantId,name,description,brand,itemNumber,specification,model,packaging,gallery,categories,referenceOffers,reviewedMaster,rating,introduction,List.of(),false,false);}
  public Entry(String productId,Long merchantId,Map<String,String> name,Map<String,String> description,String brand,String itemNumber,Map<String,String> specification,String model,String packaging,List<RecommendationItem.Picture> gallery,List<RecommendationItem.Label> categories,List<Offer> referenceOffers,boolean reviewedMaster,java.math.BigDecimal rating,Map<String,String> introduction,List<ReferenceQuoteService.CurrentPrice> referencePrices,boolean cartEnabled){this(productId,merchantId,name,description,brand,itemNumber,specification,model,packaging,gallery,categories,referenceOffers,reviewedMaster,rating,introduction,referencePrices,cartEnabled,false);}
 }
 public record Page(List<Entry> items,int page,int size,long total,boolean hasNext){}
 private record Snapshot(List<Product> eligible,Map<Long,Long> owners,Map<String,List<RecommendationItem>> linked){}
 private Snapshot snapshot(Long merchantId){return snapshot(merchantId,null);}
 private Snapshot snapshot(Long merchantId,Set<String> selectedProductIds){
  // A detail read retains the exact publication predicate, but hydrates only this
  // product and its linked issues. Never expand a private master into public facts.
  var candidates=selectedProductIds==null?null:items.findByProductIdInOrderById(selectedProductIds);
  var published=(candidates==null?posts.findByPublishedTrue():posts.findAllById(candidates.stream().map(i->i.postId).distinct().toList()).stream().filter(p->p.published).toList()).stream().filter(p->merchantId==null||merchantId.equals(p.merchantId)).toList();
  Map<Long,Long> owners=new HashMap<>();published.forEach(p->owners.put(p.id,p.merchantId));
  var originals=published.isEmpty()?List.<RecommendationItem>of():candidates==null?items.findByPostIdInOrderById(published.stream().map(p->p.id).toList()):candidates.stream().filter(i->owners.containsKey(i.postId)).toList();
  quotes.decorate(originals,false);var displayed=taxonomy.display(originals,true);
  var linked=new HashMap<String,List<RecommendationItem>>();for(var i:displayed)if(i.productId!=null)linked.computeIfAbsent(i.productId,k->new ArrayList<>()).add(i);
  java.util.function.Predicate<String> regionalVisibility=regions==null?id->true:regions.visibleProducts();
  var eligible=(selectedProductIds==null?products.findAll():products.findAllById(selectedProductIds)).stream().filter(p->!p.isDeleted()&&regionalVisibility.test(p.getId())).filter(p->merchantId==null||merchantId.equals(p.getMerchantId()))
   .filter(p->p.getVisibilityStatus()==ProductVisibility.PUBLIC||p.getVisibilityStatus()==ProductVisibility.DRAFTER_ONLY&&linked.getOrDefault(p.getId(),List.of()).stream().anyMatch(i->Objects.equals(owners.get(i.postId),p.getMerchantId())))
   .sorted(Comparator.comparing(Product::getId)).toList();
  return new Snapshot(eligible,owners,linked);
 }
 /** Marker reads share exactly the browsing predicate; this is not sale authorization. */
 @Transactional(readOnly=true)
 public Map<String,Long> visibleProductOwners(Long merchantId){
  if(merchantId!=null&&merchantId<1)throw new IllegalArgumentException("Invalid merchant");
  var result=new LinkedHashMap<String,Long>();snapshot(merchantId).eligible().forEach(p->result.put(p.getId(),p.getMerchantId()));return Collections.unmodifiableMap(result);
 }
 @Transactional(readOnly=true)
 public Page page(int page,Long merchantId){return page(page,merchantId,null);}
 @Transactional(readOnly=true)
 public Page page(int page,Long merchantId,Set<String> selectedProductIds){
  if(page<0||page>100000||merchantId!=null&&merchantId<1)throw new IllegalArgumentException("Invalid public catalog page");
  var rows=publicEntries(merchantId,selectedProductIds);
  int size=24,start=(int)Math.min((long)page*size,rows.size()),end=Math.min(start+size,rows.size());
  return new Page(rows.subList(start,end),page,size,rows.size(),end<rows.size());
 }
 /** Shared safe projection for server-side browse/search; never returns private master fallbacks. */
 @Transactional(readOnly=true)
 public List<Entry> publicEntries(Long merchantId,Set<String> selectedProductIds){
  if(merchantId!=null&&merchantId<1)throw new IllegalArgumentException("Invalid merchant");
  var snapshot=snapshot(merchantId,selectedProductIds);var owners=snapshot.owners();var linked=snapshot.linked();quotes.decorate(linked.values().stream().flatMap(List::stream).toList(),true);
  var eligible=selectedProductIds==null?snapshot.eligible():snapshot.eligible().stream().filter(p->selectedProductIds.contains(p.getId())).toList();
  var referencePrices=quotes.currentPrices(eligible);
  var visibleOwners=new HashMap<String,Long>();eligible.forEach(p->visibleOwners.put(p.getId(),p.getMerchantId()));var publicRatings=ratings==null?Map.<String,java.math.BigDecimal>of():ratings.publicRatings(visibleOwners);
  // Current public masters use the same primary-path resolution as browse/admin. Reference-only
  // entries below keep their immutable published category facts, including retired labels.
  var resolved=categoryPaths==null?Map.<String,ProductCategoryPathResolver.ResolvedCategory>of():categoryPaths.resolveAll(eligible.stream().filter(p->p.getVisibilityStatus()==ProductVisibility.PUBLIC).toList());
  var nodeLabels=new HashMap<String,RecommendationItem.Label>();
  if(categoryNodes!=null)categoryNodes.findAllById(resolved.values().stream().map(ProductCategoryPathResolver.ResolvedCategory::categoryId).distinct().toList()).forEach(n->nodeLabels.put(n.getId(),new RecommendationItem.Label(n.getId(),n.getName())));
  return eligible.stream().map(p->{
   var offers=linked.getOrDefault(p.getId(),List.of()).stream().filter(i->Objects.equals(owners.get(i.postId),p.getMerchantId())).sorted(Comparator.comparing((RecommendationItem i)->i.postId).reversed().thenComparing(i->i.id)).map(i->new Offer(i.postId,i)).toList();
   var data=p.getCatalogData();var source=offers.isEmpty()?null:offers.get(0).facts();
   // A reference-only master grants no new disclosure: reuse exactly its existing public DTO.
   // In particular, an empty legacy gallery/brand must not fall back to private master fields.
   if(p.getVisibilityStatus()!=ProductVisibility.PUBLIC){
    return new Entry(p.getId(),p.getMerchantId(),Map.copyOf(legacyText(source,"name")),Map.copyOf(legacyText(source,"description")),source.brand,source.itemNumber,Map.copyOf(legacyText(source,"specification")),source.model,source.packaging,List.copyOf(source.gallery),List.copyOf(source.categories),offers,source.catalogDriven,publicRatings.get(p.getId()),introduction(p,offers),referencePrices.getOrDefault(p.getId(),List.of()),false);
   }
   var ids=data==null?(p.getCategoryId()==null?List.<String>of():List.of(p.getCategoryId())):data.categoryIds()==null?List.<String>of():data.categoryIds();
   var path=resolved.get(p.getId());
   var label=path==null?null:nodeLabels.get(path.categoryId());
   var labels=label!=null?List.of(label):categories.findAllById(ids).stream().map(c->new RecommendationItem.Label(c.getId(),c.getName())).toList();
   List<RecommendationItem.Picture> gallery=source==null||source.gallery==null||source.gallery.isEmpty()?p.getMediaGallery().stream().filter(m->m.isVisible()&&m.getType()==MediaType.IMAGE&&m.getUrl()!=null).map(m->new RecommendationItem.Picture(UUID.nameUUIDFromBytes(m.getUrl().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString(),m.getUrl(),null,m.getSourceUrl(),m.getUrl(),null,null)).toList():source.gallery;
   // Reviewed masters own metadata. Legacy public sources remain unchanged, never guessed/split.
   Map<String,String> names=storedText(p.getName()),descriptions=storedText(p.getDescription()),spec=data==null?Map.of():storedText(data.specification());String brand=p.getBrand(),model=data==null?null:data.model(),pack=data==null?null:data.packaging();
   if(data==null&&source!=null){names=legacyText(source,"name");descriptions=legacyText(source,"description");spec=legacyText(source,"specification");if(brand==null||brand.isBlank())brand=source.brand;model=source.model;pack=source.packaging;}
   boolean imagePending=p.getAttributes().get("quickPublishBatch")!=null&&!p.getAttributes().get("quickPublishBatch").isBlank()
     &&p.getMediaGallery().stream().noneMatch(m->m.isVisible()&&m.getType()==MediaType.IMAGE&&m.getUrl()!=null&&!m.getUrl().isBlank());
   return new Entry(p.getId(),p.getMerchantId(),Map.copyOf(names),Map.copyOf(descriptions),brand,p.getItemNumber(),Map.copyOf(spec),model,pack,List.copyOf(gallery),labels,offers,data!=null,publicRatings.get(p.getId()),introduction(p,offers),referencePrices.getOrDefault(p.getId(),List.of()),p.publiclyCartEnabled(),imagePending);
  }).toList();
 }
 /** Current editorial copy is separate from immutable historical offer facts. */
 private static Map<String,String> introduction(Product product,List<Offer> offers){
  if(product.getCatalogData()==null)return Map.of();
  if(product.getVisibilityStatus()!=ProductVisibility.PUBLIC&&(product.getItemNumber()==null||product.getItemNumber().isBlank()||offers.isEmpty()||offers.stream().anyMatch(o->!product.getItemNumber().equals(o.facts().itemNumber))))return Map.of();
  return storedText(product.getDescription());
 }
 /** Blank strings are not a stored language. Review metadata is not consulted. */
 private static Map<String,String> storedText(Map<String,String> input){
  if(input==null||input.isEmpty())return Map.of();
  var result=new LinkedHashMap<String,String>();
  input.forEach((key,value)->{if(key!=null&&value!=null&&!value.isBlank())result.put(key,value);});
  return Map.copyOf(result);
 }
 private static Map<String,String> legacyText(RecommendationItem i,String field){var result=new HashMap<String,String>();String original=field.equals("name")?i.name:field.equals("description")?i.description:i.specification;if(original!=null&&!original.isBlank())result.put("ja-JP",original);if(i.translations!=null)for(var e:i.translations.entrySet()){if(e.getValue()==null)continue;String value=field.equals("name")?e.getValue().name():field.equals("description")?e.getValue().description():e.getValue().specification();if(value!=null&&!value.isBlank())result.put(e.getKey(),value);}return result;}
}
