package com.bobbuy.service;
import static com.bobbuy.test.RecommendationPublicationFixtures.*;
import com.bobbuy.model.*;
import com.bobbuy.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real existing public taxonomy and quotation projection, repository inputs only are synthetic. */
class PublicProductCatalogProjectionTest {
 private final ProductRepository products=mock(ProductRepository.class);
 private final RecommendationPostRepository posts=mock(RecommendationPostRepository.class);
 private final RecommendationItemRepository items=mock(RecommendationItemRepository.class);
 private final CategoryRepository categories=mock(CategoryRepository.class);
 private final RecommendationTaxonomyService taxonomy=new RecommendationTaxonomyService(categories,mock(SupplierRepository.class),mock(UserRepository.class),products,posts);
 private final ReferenceQuoteService quotes=new ReferenceQuoteService(mock(ReferenceQuoteRevisionRepository.class),new ObjectMapper(),items,posts,com.bobbuy.test.PriceDocumentFixtures.repository());
 private final PublicProductCatalogService catalog=new PublicProductCatalogService(products,posts,items,taxonomy,quotes,categories);
 private Product p;private RecommendationItem original;
 private void setup(boolean canonical){
  p=new Product();p.setId("reference-only");p.setMerchantId(1001L);p.setVisibilityStatus(ProductVisibility.DRAFTER_ONLY);p.setName(Map.of("ja-JP","Master name"));p.setDescription(Map.of("ja-JP","Master description"));p.setBrand("Master brand");p.setItemNumber("MASTER ITEM");
  var visible=new MediaGalleryItem();visible.setType(MediaType.IMAGE);visible.setVisible(true);visible.setUrl("https://example.invalid/visible.jpg");var hidden=new MediaGalleryItem();hidden.setType(MediaType.IMAGE);hidden.setVisible(false);hidden.setUrl("https://example.invalid/PRIVATE.jpg");p.setMediaGallery(List.of(visible,hidden));
  if(canonical)p.setCatalogData(new ProductCatalogData(Map.of("ja-JP","Master spec"),"Master model","2 x 10",List.of(),null,null,null,null));
  original=new RecommendationItem();original.id=1L;original.postId=7L;original.productId=p.getId();original.name="Original published name";original.itemNumber="SOURCE ITEM";original.specification="Source spec";original.description="Published description";original.imageUrl="https://example.invalid/PRIVATE_RAW_IMAGE";
  var post=new RecommendationPost();post.id=7L;post.merchantId=1001L;legacyPost(post);if(canonical)reviewedReadItem(original,p,post);else legacyItem(original,post);
  when(products.findAll()).thenReturn(List.of(p));when(products.findAllById(any())).thenReturn(List.of(p));when(products.deletedIds()).thenReturn(Set.of());when(posts.findByPublishedTrue()).thenReturn(List.of(post));when(posts.findAllById(any())).thenReturn(List.of(post));when(items.findByPostIdInOrderById(List.of(7L))).thenReturn(List.of(original));when(items.findByProductIdInOrderById(any())).thenReturn(List.of(original));
 }
 @Test void legacyDrafterFieldsExactlyReusePublishedProjectionWithoutMasterFallback(){setup(false);var published=taxonomy.display(List.of(original),true).get(0);var entry=catalog.page(0,null).items().get(0);assertThat(entry.name()).containsEntry("ja-JP",published.name);assertThat(entry.description()).containsEntry("ja-JP",published.description);assertThat(entry.specification()).containsEntry("ja-JP",published.specification);assertThat(entry.brand()).isNull();assertThat(entry.itemNumber()).isEqualTo(published.itemNumber);assertThat(entry.gallery()).isEqualTo(published.gallery).isEmpty();assertThat(entry.categories()).isEqualTo(published.categories);assertThat(entry.referenceOffers().get(0).facts().imageUrl).isNull();assertThat(p.getBrand()).isEqualTo("Master brand");verify(products,never()).save(any());}
 @Test void canonicalDrafterUsesExactlyAlreadyPublicMasterProjectionAndVisibleMedia(){setup(true);var published=taxonomy.display(List.of(original),true).get(0);var entry=catalog.page(0,null).items().get(0);assertThat(entry.name()).containsEntry("ja-JP",published.name);assertThat(entry.brand()).isEqualTo(published.brand);assertThat(entry.model()).isEqualTo(published.model);assertThat(entry.packaging()).isEqualTo(published.packaging);assertThat(entry.gallery()).isEqualTo(published.gallery).extracting(RecommendationItem.Picture::url).containsExactly("https://example.invalid/visible.jpg");assertThat(entry.reviewedMaster()).isTrue();assertThat(entry.referenceOffers().get(0).facts().sourceFacts).isNull();}
 @Test void withdrawalRemovesDrafterEntryWithoutChangingVisibilityOrSaleData(){setup(true);assertThat(catalog.page(0,null).total()).isEqualTo(1);when(posts.findByPublishedTrue()).thenReturn(List.of());assertThat(catalog.page(0,null).total()).isZero();assertThat(p.getVisibilityStatus()).isEqualTo(ProductVisibility.DRAFTER_ONLY);verify(products,never()).save(any());}
 private void reviewIntroduction(){
  p.setDescription(Map.of("ja-JP","現在の商品紹介","zh-CN","当前商品介绍","zh-TW","目前商品介紹","en-US","Current product introduction"));
  var d=p.getCatalogData();p.setCatalogData(new ProductCatalogData(d.specification(),d.model(),d.packaging(),d.categoryIds(),d.supplierId(),ProductCatalogService.sourceHash(p),1001L,java.time.Instant.parse("2026-11-12T00:00:00Z")));
 }
 @Test void currentReviewedIntroductionDoesNotRewritePublishedSnapshot(){
  setup(true);var snapshot=original.publicationSnapshot;var historical=catalog.page(0,null).items().get(0);reviewIntroduction();
  var entry=catalog.page(0,null).items().get(0);
  assertThat(entry.introduction()).hasSize(4).containsEntry("en-US","Current product introduction");
  assertThat(entry.description()).isEqualTo(historical.description());assertThat(entry.specification()).isEqualTo(historical.specification());assertThat(entry.gallery()).isEqualTo(historical.gallery());
  assertThat(original.publicationSnapshot).isSameAs(snapshot);assertThat(entry.referenceOffers().get(0).facts().description).isEqualTo("Master description");
  assertThat(p.getVisibilityStatus()).isEqualTo(ProductVisibility.DRAFTER_ONLY);verify(products,never()).save(any());
 }
 @Test void storedIntroductionIsShownWithoutReviewMetadata(){
  setup(true);assertThat(catalog.page(0,null).items().get(0).introduction()).containsEntry("ja-JP","Master description");
  reviewIntroduction();p.setDescription(Map.of("ja-JP","Replacement introduction","zh-CN","替换介绍"));
  assertThat(catalog.page(0,null).items().get(0).introduction()).containsEntry("zh-CN","替换介绍").containsEntry("ja-JP","Replacement introduction");
 }
 @Test void publicReviewedMasterNeedsNoHistoricalOfferToDisplayIntroduction(){
  setup(true);p.setVisibilityStatus(ProductVisibility.PUBLIC);reviewIntroduction();when(posts.findByPublishedTrue()).thenReturn(List.of());
  assertThat(catalog.page(0,null).items().get(0).introduction()).containsEntry("zh-TW","目前商品介紹");
 }
 @Test void itemMismatchOrUnknownItemCannotExposeReferenceOnlyCurrentCopy(){
  setup(true);reviewIntroduction();p.setItemNumber("DIFFERENT");reviewIntroduction();assertThat(catalog.page(0,null).items().get(0).introduction()).isEmpty();
  p.setItemNumber(null);reviewIntroduction();assertThat(catalog.page(0,null).items().get(0).introduction()).isEmpty();
 }
 @Test void privateUnlinkedDeletedOrForeignOwnedReferencesDoNotGainEligibility(){
  setup(true);reviewIntroduction();when(items.findByPostIdInOrderById(List.of(7L))).thenReturn(List.of());assertThat(catalog.page(0,null).items()).isEmpty();
  when(items.findByPostIdInOrderById(List.of(7L))).thenReturn(List.of(original));p.setMerchantId(2002L);assertThat(catalog.page(0,null).items()).isEmpty();
  p.setMerchantId(1001L);p.setDeletedAt(java.time.Instant.parse("2026-11-12T00:00:00Z"));assertThat(catalog.page(0,null).items()).isEmpty();
 }
 @Test void currentPublicMasterUsesNewPathWhileReferenceHistoryRetainsItsPublishedCategories(){
  setup(true);p.setVisibilityStatus(ProductVisibility.PUBLIC);
  var paths=mock(ProductCategoryPathResolver.class);var nodes=mock(CategoryTreeNodeRepository.class);
  var leaf=new CategoryTreeNode("synthetic-leaf",null,Map.of("ja-JP","新分類"),List.of("synthetic-leaf"),0,null);
  when(paths.resolveAll(any())).thenReturn(Map.of(p.getId(),new ProductCategoryPathResolver.ResolvedCategory(ProductCategoryPathResolver.Source.PRIMARY_PATH,leaf.getId())));
  when(nodes.findAllById(any())).thenReturn(List.of(leaf));
  var current=new PublicProductCatalogService(products,posts,items,taxonomy,quotes,categories,null,paths,nodes);
  assertThat(current.page(0,null).items().get(0).categories()).containsExactly(new RecommendationItem.Label(leaf.getId(),leaf.getName()));
  verify(paths).resolveAll(List.of(p));verify(nodes).findAllById(List.of(leaf.getId()));
  p.setVisibilityStatus(ProductVisibility.DRAFTER_ONLY);
  assertThat(current.page(0,null).items().get(0).categories()).isEmpty();
  assertThat(p.getCatalogData().categoryIds()).isEmpty();
 }
 @Test void rapidPhotoMarkerReachesPublicCardAndDetailOnlyUntilAFormalImageExists() throws Exception {
  var pending=publicProduct("rapid-pending");pending.setAttributes(Map.of("quickPublishBatch","private-batch-id"));
  var legacy=publicProduct("legacy");
  var imaged=publicProduct("rapid-imaged");imaged.setAttributes(Map.of("quickPublishBatch","private-batch-id"));
  var formal=new MediaGalleryItem();formal.setType(MediaType.IMAGE);formal.setVisible(true);formal.setUrl("https://example.invalid/formal.jpg");imaged.setMediaGallery(List.of(formal));
  var rows=List.of(pending,legacy,imaged);
  when(products.findAll()).thenReturn(rows);when(products.findAllById(any())).thenAnswer(call->{Set<String> ids=new HashSet<>(call.getArgument(0));return rows.stream().filter(product->ids.contains(product.getId())).toList();});
  when(posts.findByPublishedTrue()).thenReturn(List.of());when(items.findByPostIdInOrderById(any())).thenReturn(List.of());
  var markerService=mock(ProductMarkerService.class);when(markerService.browseAssignments(any())).thenReturn(List.of());
  var browse=new PublicProductBrowseService(catalog,markerService);

  var cards=browse.browse(0,null,"","","en-US",false,null).items();
  assertThat(cards).filteredOn(PublicProductBrowseService.Card::rapidListingImagePending).extracting(PublicProductBrowseService.Card::productId).containsExactly("rapid-pending");
  assertThat(browse.detail("rapid-pending",null).item().rapidListingImagePending()).isTrue();
  assertThat(browse.detail("legacy",null).item().rapidListingImagePending()).isFalse();
  assertThat(browse.detail("rapid-imaged",null).item().rapidListingImagePending()).isFalse();
  assertThat(new ObjectMapper().writeValueAsString(cards)).doesNotContain("private-batch-id","quickPublishBatch");
 }
 @Test void manualPublicProductKeepsStoredLocalesWhenReviewMetadataIsAbsent(){
  var manual=publicProduct("manual-67620");
  manual.setItemNumber("67620");
  manual.setName(Map.of("ja-JP","アメリカ産ザクロ 4玉","zh-CN","美国石榴4个","zh-TW","美國石榴4個","en-US","US pomegranate 4"));
  manual.setDescription(Map.of("ja-JP","日文介绍","zh-CN","中文介绍"));
  manual.setCatalogData(new ProductCatalogData(Map.of("ja-JP","4玉","zh-CN","4个","","  "),null,null,List.of(),null,null,null,null));
  var older=publicProduct("legacy-589778");
  older.setItemNumber("589778");
  older.setName(Map.of("ja-JP","キウイ","zh-CN","佳沛绿奇异果","zh-TW","佳沛綠奇異果","en-US","Green kiwi"));
  older.setDescription(Map.of("ja-JP","古い紹介","zh-CN","老介绍"));
  older.setCatalogData(new ProductCatalogData(Map.of("ja-JP","1.6kg","zh-CN","1.6千克"),null,null,List.of(),null,null,1L,java.time.Instant.parse("2026-11-01T00:00:00Z")));
  var data=older.getCatalogData();
  older.setCatalogData(new ProductCatalogData(data.specification(),data.model(),data.packaging(),data.categoryIds(),data.supplierId(),ProductCatalogService.sourceHash(older),data.reviewedBy(),data.reviewedAt()));
  var rows=List.of(manual,older);
  when(products.findAll()).thenReturn(rows);when(products.findAllById(any())).thenAnswer(call->{Set<String> ids=new HashSet<>(call.getArgument(0));return rows.stream().filter(product->ids.contains(product.getId())).toList();});
  when(posts.findByPublishedTrue()).thenReturn(List.of());when(items.findByPostIdInOrderById(any())).thenReturn(List.of());
  var markerService=mock(ProductMarkerService.class);when(markerService.browseAssignments(any())).thenReturn(List.of());
  var browse=new PublicProductBrowseService(catalog,markerService);
  var created=browse.browse(0,null,"67620","","zh-CN",false,null).items();
  assertThat(created).extracting(PublicProductBrowseService.Card::productId).containsExactly("manual-67620");
  assertThat(created.get(0).name()).containsEntry("zh-CN","美国石榴4个").containsEntry("ja-JP","アメリカ産ザクロ 4玉").doesNotContainKey("");
  assertThat(created.get(0).specification()).containsEntry("zh-CN","4个").doesNotContainKey("");
  assertThat(browse.detail("manual-67620",null).item().introduction()).containsEntry("zh-CN","中文介绍").containsEntry("ja-JP","日文介绍");
  var kept=browse.browse(0,null,"589778","","zh-CN",false,null).items().get(0);
  assertThat(kept.name()).containsEntry("zh-CN","佳沛绿奇异果").containsEntry("en-US","Green kiwi");
  assertThat(kept.specification()).containsEntry("zh-CN","1.6千克");
  assertThat(ProductCatalogService.translationsCurrent(older)).isTrue();
  assertThat(ProductCatalogService.translationsCurrent(manual)).isFalse();
 }
 private static Product publicProduct(String id){var product=new Product();product.setId(id);product.setMerchantId(1001L);product.setVisibilityStatus(ProductVisibility.PUBLIC);product.setName(Map.of("ja-JP",id));product.setDescription(Map.of());product.setItemNumber(id);return product;}
}

