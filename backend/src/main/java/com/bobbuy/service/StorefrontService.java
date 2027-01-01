package com.bobbuy.service;

import com.bobbuy.api.response.*;
import com.bobbuy.livecart.LiveCartService;
import com.bobbuy.model.*;
import com.bobbuy.repository.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StorefrontService {
    @org.springframework.beans.factory.annotation.Autowired private OrderWriteCoordinator orderWriters;
    @org.springframework.beans.factory.annotation.Autowired private LiveCartService liveCart;
    private final UserRepository users;
    private final TripRepository trips;
    private final ProductRepository products;
    private final OrderHeaderRepository orders;
    private final EmailChallengeRepository challenges;
    private final MerchantCustomerRepository relations;
    private final CheckoutIdentityRepository identities;
    private final AuthService auth;
    private final PasswordEncoder passwords;
    private final AccountMailProperties accountMail;
    private final ProductSaleService sales;
    private final MailSettingsService mailSettings;
    private final SecureRandom random = new SecureRandom();
    @org.springframework.beans.factory.annotation.Autowired private SelfProfileService profiles;
    @org.springframework.beans.factory.annotation.Autowired private RegistrationCleanup cleanup;
    @org.springframework.beans.factory.annotation.Value("${bobbuy.registration.enabled:true}")
    private boolean registrationEnabled = true;
    @org.springframework.beans.factory.annotation.Value("${bobbuy.registration.require-manual-approval:false}")
    private boolean requireManualApproval;
    @org.springframework.beans.factory.annotation.Value("${bobbuy.registration.test-enabled:false}")
    private boolean testRegistrationEnabled;
    @org.springframework.beans.factory.annotation.Value("${bobbuy.registration.require-protected-delivery:false}")
    private boolean requireProtectedDelivery;
    @org.springframework.beans.factory.annotation.Value("${bobbuy.auth-abuse.enabled:false}")
    private boolean registrationAbuseEnabled;
    @org.springframework.beans.factory.annotation.Autowired private RegionalShelfService regions;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entities;

    public StorefrontService(UserRepository users, TripRepository trips, ProductRepository products,
            OrderHeaderRepository orders, EmailChallengeRepository challenges, MerchantCustomerRepository relations,
            CheckoutIdentityRepository identities, AuthService auth, PasswordEncoder passwords,
            AccountMailProperties accountMail,ProductSaleService sales,MailSettingsService mailSettings) {
        this.users = users; this.trips = trips; this.products = products; this.orders = orders;
        this.challenges = challenges; this.relations = relations; this.identities = identities;
        this.auth = auth; this.passwords = passwords; this.accountMail = accountMail; this.sales=sales; this.mailSettings=mailSettings;
    }

    public List<PublicTrip> publicTrips() {
        return publicTrips(false);
    }

    /** Display context is broader than permission to place a new booking. */
    public List<PublicTrip> publicTrips(boolean includeCurrent) {
        return trips.findAll().stream().filter(t -> bookable(t)
                || (includeCurrent && t.getStatus() == TripStatus.IN_PROGRESS && t.getDeliveryDate() != null))
            .sorted(Comparator.comparing(Trip::getDeliveryDate))
            .map(t -> new PublicTrip(t.getId(), t.getAgentId(),
                users.findById(t.getAgentId()).map(User::getName).orElse("Bobuy"),
                t.getDeliveryArea(), t.getDeliveryDate())).toList();
    }

    public List<PublicProduct> publicProducts() {
        return publicProducts(null);
    }
    /** Same sale policy, bounded requested identities; no new sale eligibility. */
    public List<PublicProduct> publicProducts(List<String> ids) {
        if(ids!=null&&(ids.isEmpty()||ids.size()>24||ids.stream().anyMatch(id->id==null||id.isBlank()||id.length()>255)||new HashSet<>(ids).size()!=ids.size()))throw new ApiException(ErrorCode.INVALID_REQUEST,"Invalid sale product IDs");
        java.util.function.Predicate<String> regionalVisibility=regions==null?id->true:regions.visibleProducts();
        return products.findAll().stream().filter(p->regionalVisibility.test(p.getId())).sorted(Comparator.comparing(Product::getId))
            .filter(p->ids==null||ids.contains(p.getId()))
            .filter(p->p.getVisibilityStatus()==ProductVisibility.PUBLIC)
            .flatMap(p->sales.quote(p).stream().map(q->new PublicProduct(p.getId(),p.getMerchantId(),p.getName(),ids==null?p.getDescription():Map.of(),p.getBrand(),q.amount().doubleValue(),
                p.getCategoryId(),ids==null?p.getMediaGallery().stream().filter(MediaGalleryItem::isVisible).filter(m->m.getType()==MediaType.IMAGE).map(MediaGalleryItem::getUrl).toList():List.of(),
                q.currency(),q.unit(),q.revision(),p.getOrderMethod()==OrderMethod.PRE_ORDER,q.priceToken(),q.regularAmount(),q.adjustmentId(),q.validFrom(),q.validUntil(),q.priceChange(),p.publiclyCartEnabled()))).toList();
    }

    @Transactional
    public User register(Registration request) {
        String username = request.username().trim().toLowerCase(Locale.ROOT);
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        boolean allowed = registrationEnabled || (testRegistrationEnabled && cleanup.isConfigured(username, email));
        if (!allowed || (requireProtectedDelivery && !registrationAbuseEnabled)) {
            throw registrationUnavailable();
        }
        requireVerificationDelivery();
        return registerCustomer(request, username, email);
    }

    @Transactional
    public User registerAccount(AccountRegistration request) {
        // Self-service identities are always customers; roles are managed only
        // through the existing protected platform-administrator workflow.
        return register(request.account());
    }

    private User registerCustomer(Registration request, String username, String email) {
        if (request.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) throw invalid("密码 UTF-8 长度最多 72 字节");
        if (users.findByUsernameIgnoreCase(username).isPresent() || users.existsByEmailIgnoreCase(email)) {
            throw invalid("用户名或邮箱已被使用");
        }
        User user = new User(nextId(), username, Role.CUSTOMER, 0);
        user.setUsername(username); user.setEmail(email);
        user.setPasswordHash(passwords.encode(request.password()));
        user.setEnabled(!requireManualApproval);
        users.saveAndFlush(user);
        cleanup.markNewRegistration(user);
        if (user.isEnabled()) sendChallenge(user);
        return user;
    }

    @Transactional
    public void resend(Authentication authentication) {
        requireVerificationDelivery();
        User user = profiles.lockCurrent(authentication);
        if (user.getEmailVerifiedAt() != null) return;
        EmailChallenge prior = challenges.findById(user.getId()).orElse(null);
        if (prior != null && prior.sentAt.plusSeconds(60).isAfter(Instant.now())) {
            throw invalid("请在一分钟后重新发送验证码");
        }
        sendChallenge(user);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public void verify(Authentication authentication, String code) {
        User user = profiles.lockCurrent(authentication);
        if (user.getEmailVerifiedAt() != null) return;
        EmailChallenge challenge = challenges.findById(user.getId()).orElseThrow(() -> invalid("请重新获取验证码"));
        if (challenge.attempts >= 5 || !challenge.expiresAt.isAfter(Instant.now())) throw invalid("验证码已失效");
        challenge.attempts++;
        challenges.saveAndFlush(challenge);
        if (!passwords.matches(code, challenge.codeHash)) throw invalid("验证码不正确");
        user.setEmailVerifiedAt(Instant.now());
        users.save(user);
        // Consumed codes stay unusable, but sentAt must survive verification so
        // changing the email immediately afterwards cannot reset the throttle.
        SelfProfileService.invalidateChallenge(challenges, user.getId());
    }

    private void requireVerificationDelivery() {
        if (requireProtectedDelivery && (!accountMail.isDeliveryEnabled() || !mailSettings.protectedDeliveryReady())) {
            throw registrationUnavailable();
        }
    }

    private ApiException registrationUnavailable() {
        return new ApiException(ErrorCode.SERVICE_UNAVAILABLE, "error.registration.unavailable");
    }

    private void sendChallenge(User user) {
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
        EmailChallenge challenge = new EmailChallenge();
        challenge.userId = user.getId(); challenge.codeHash = passwords.encode(code);
        challenge.sentAt = Instant.now(); challenge.expiresAt = challenge.sentAt.plusSeconds(600);
        challenges.saveAndFlush(challenge);
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(accountMail.getFromAddress()); message.setTo(user.getEmail());
        VerificationMailTemplate.apply(message,code,org.springframework.context.i18n.LocaleContextHolder.getLocale(), accountMail.getPublicBaseUrl());
        // Legacy BOBUY_MAIL_* fallback is retired. Account delivery is opt-in and
        // can only use an enabled setting whose password is encrypted by #84.
        if(accountMail.isDeliveryEnabled() && !mailSettings.sendIfConfigured(message)) {
            throw new IllegalStateException("Verification email delivery is enabled but SMTP settings are missing");
        }
    }

    @Transactional
    public CheckoutResult checkout(Authentication authentication, Checkout request) {
        User user = lockedCustomer(authentication);
        String businessId = "WEB-" + user.getId() + "-" + request.requestId();
        String payloadHash = CheckoutFingerprint.of(request);
        Optional<OrderHeader> prior = orders.findByBusinessId(businessId);
        if (prior.isPresent()) {
            OrderHeader existing = prior.get();
            if (existing.getCheckoutPayloadHash() != null) {
                if (!existing.getCheckoutPayloadHash().equals(payloadHash)) throw invalid("checkout.request_conflict");
                return result(existing, user);
            }
            Map<String, Integer> previous = new TreeMap<>();
            existing.getLines().forEach(l -> previous.put(l.getSkuId(), l.getQuantity()));
            if (!existing.getTripId().equals(request.tripId()) || !previous.equals(quantities(request.items())) || !existing.getCurrency().equals(request.currency()==null?"JPY":request.currency())) {
                throw invalid("重复请求与原订单内容不一致，请刷新购物车");
            }
            return result(existing, user);
        }
        if (accountMail.isRequireVerifiedEmailForCheckout() && user.getEmailVerifiedAt() == null) {
            throw invalid("checkout.email_verification_required");
        }
        // Retry of an existing order must precede this NEW-order profile requirement.
        var delivery = OrderDeliverySnapshot.capture(user.getDefaultAddress());
        Trip trip = Optional.of(orderWriters.trip(request.tripId())).filter(this::bookable)
            .orElseThrow(() -> invalid("该行程暂不可下单，请重新选择"));
        orderWriters.requireLegacyFlow(trip.getId());
        OrderHeader order = new OrderHeader(businessId, user.getId(), trip.getId());
        order.setDeliverySnapshot(delivery);
        order.setCheckoutPayloadHash(payloadHash);
        order.setId(nextId());
        BigDecimal total = BigDecimal.ZERO;
        var quantities=quantities(request.items());
        if (request.liveCart() != null) {
            liveCart.consumeStorefrontOrder(request.liveCart().id(), request.liveCart().version(), user.getId(), trip.getAgentId(), quantities);
        }
        Map<String,Product> lockedProducts=new LinkedHashMap<>();
        for (String productId:quantities.keySet()) {
            Product product = products.lockById(productId)
                .filter(p -> p.getVisibilityStatus() == ProductVisibility.PUBLIC)
                .filter(p -> trip.getAgentId().equals(p.getMerchantId()))
                .orElseThrow(() -> invalid("商品已下架，请刷新购物车"));
            if (regions != null && !regions.checkoutAllowed(productId, trip.getId(), user.getDefaultAddress().getAreaCode())) {
                throw invalid("checkout.region_unavailable");
            }
            lockedProducts.put(productId,product);
        }
        // Wait for all sorted product locks before choosing the common pricing
        // timestamp; a concurrent approval cannot retain a pre-expiry quote.
        Instant pricedAt=sales.now();
        for (var entry:quantities.entrySet()) {
            Product product=lockedProducts.get(entry.getKey());
            var quote=sales.quoteAt(product,pricedAt).orElseThrow(()->invalid("sale.unavailable"));
            if(!quote.currency().equals(request.currency()==null?"JPY":request.currency()))throw invalid("sale.mixed_currency");
            var supplied=request.items().stream().filter(i->i.productId().equals(product.getId())).toList();
            if(supplied.stream().anyMatch(i->(i.currency()!=null&&!i.currency().equals(quote.currency()))
                ||!Objects.equals(i.priceToken(),quote.priceToken())
                ||(quote.revision()>0&&(i.priceRevision()==null||i.priceRevision()!=quote.revision()))))throw invalid("pricing.quote_changed");
            OrderLine line = new OrderLine(product.getId(), product.getName().getOrDefault("zh-CN", product.getName().values().stream().findFirst().orElse(product.getId())),
                quote.unit(), entry.getValue(), quote.amount().doubleValue());
            OrderProductSnapshot.capture(line,product);line.setCurrency(quote.currency());line.setPriceRevision(quote.revision());line.setId(nextId());
            line.setQuotedAmount(quote.amount());line.setRegularAmount(quote.regularAmount());line.setPriceAdjustmentId(quote.adjustmentId());line.setPriceChannel(quote.channel());line.setPricedAt(pricedAt);
            order.addLine(line);
            total = total.add(quote.amount().multiply(BigDecimal.valueOf(entry.getValue())));
        }
        order.setCurrency(request.currency()==null?"JPY":request.currency());
        order.setTotalAmount(total.doubleValue());
        order.retainProductIdentities();orders.saveAndFlush(order);
        String key = trip.getAgentId() + ":" + user.getId();
        if (!relations.existsById(key)) {
            MerchantCustomer relation = new MerchantCustomer(); relation.id = key;
            relation.merchantId = trip.getAgentId(); relation.customerId = user.getId(); relations.save(relation);
        }
        return result(order, user);
    }

    private Map<String, Integer> quantities(List<Item> items) {
        Map<String, Integer> result = new TreeMap<>();
        for (Item item : items) {
            int total = result.getOrDefault(item.productId(), 0) + item.quantity();
            if (total > 99) throw invalid("每种商品最多 99 件");
            result.put(item.productId(), total);
        }
        return result;
    }

    public List<CustomerRelation> customers(Authentication authentication) {
        Long merchantId = auth.currentUser(authentication).id();
        Set<Long> customerIds = new HashSet<>();
        orders.findAll().stream().filter(o -> ownedTrip(o.getTripId(), merchantId)).forEach(o -> customerIds.add(o.getCustomerId()));
        return customerIds.stream().filter(Objects::nonNull).sorted().map(id -> {
            User user = users.findById(id).orElseThrow();
            MerchantCustomer relation = relations.findById(merchantId + ":" + id).orElse(null);
            return new CustomerRelation(id, user.getName(), user.getEmailVerifiedAt() != null,
                relation != null && relation.approvedAt != null, relation == null ? null : relation.approvedAt);
        }).toList();
    }

    @Transactional
    public void approve(Authentication authentication, Long customerId) {
        Long merchantId = auth.currentUser(authentication).id();
        users.lockById(customerId).filter(u -> u.hasRole(Role.CUSTOMER))
            .orElseThrow(() -> invalid("客户不存在"));
        boolean hasOrder = orders.findByCustomerId(customerId).stream().anyMatch(o -> ownedTrip(o.getTripId(), merchantId));
        if (!hasOrder) throw new ApiException(ErrorCode.FORBIDDEN, "仅可激活向本商家下过单的客户");
        String key = merchantId + ":" + customerId;
        MerchantCustomer relation = relations.findById(key).orElseGet(MerchantCustomer::new);
        relation.id = key; relation.merchantId = merchantId; relation.customerId = customerId;
        if (relation.approvedAt == null) { relation.approvedAt = Instant.now(); relation.approvedBy = merchantId; }
        relations.save(relation);
    }

    private boolean ownedTrip(Long tripId, Long merchantId) {
        return trips.findById(tripId).map(t -> merchantId.equals(t.getAgentId())).orElse(false);
    }
    private CheckoutResult result(OrderHeader order, User user) {
        Trip trip = trips.findById(order.getTripId()).orElseThrow();
        boolean approved = relations.findById(trip.getAgentId() + ":" + user.getId()).map(r -> r.approvedAt != null).orElse(false);
        return new CheckoutResult(order.getId(), order.getTotalAmount(), order.getStatus().name(), user.getEmailVerifiedAt() != null, approved,order.getCurrency());
    }
    private User lockedCustomer(Authentication authentication) {
        User user = users.lockById(auth.currentUser(authentication).id())
            .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "请使用客户账户下单"));
        // Auth lookup can already have attached this entity before waiting on the lock.
        entities.refresh(user, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if (!user.hasRole(Role.CUSTOMER)) throw new ApiException(ErrorCode.FORBIDDEN, "请使用客户账户下单");
        return user;
    }
    private boolean bookable(Trip trip) {
        return trip.bookableOn(LocalDate.now());
    }
    private Long nextId() { return identities.saveAndFlush(new CheckoutIdentity()).id; }
    private ApiException invalid(String message) { return new ApiException(ErrorCode.INVALID_REQUEST, message); }

    public record Registration(@NotBlank @Pattern(regexp = "[a-zA-Z0-9_]{3,40}") String username,
        @NotBlank @Size(min = 8, max = 72) String password, @NotBlank @Email @Size(max = 254) String email) {}
    public record AccountRegistration(@NotNull @Valid Registration account) {}
    public record PublicTrip(Long id, Long merchantId, String merchantName, String deliveryArea, LocalDate deliveryDate) {}
    public record PublicProduct(String id, Long merchantId, Map<String,String> name, Map<String,String> description, String brand,
        double price, String categoryId, List<String> images,String currency,String saleUnit,long priceRevision,boolean recommendationReady,String priceToken,BigDecimal regularPrice,Long priceAdjustmentId,Instant priceValidFrom,Instant priceValidUntil,RecommendationItem.PriceChange priceChange,boolean cartEnabled) {}
    public record Item(@NotBlank @Size(max = 255) String productId, @Min(1) @Max(99) int quantity,@PositiveOrZero Long priceRevision,@Pattern(regexp="[A-Z]{3}") String currency,@Size(max=64) String priceToken) {
        public Item(String productId,int quantity){this(productId,quantity,null,null,null);}
    }
    public record LiveCartRevision(@Positive long id, @PositiveOrZero long version) {}
    public record Checkout(@NotNull UUID requestId, @NotNull Long tripId, @NotEmpty @Size(max = 50) List<@NotNull @Valid Item> items,
                           @Pattern(regexp="[A-Z]{3}") String currency, @Valid LiveCartRevision liveCart) {
        public Checkout(UUID requestId,Long tripId,List<Item> items,String currency){this(requestId,tripId,items,currency,null);}
        public Checkout(UUID requestId,Long tripId,List<Item> items){this(requestId,tripId,items,"JPY");}
    }
    public record CheckoutResult(Long orderId, double total, String status, boolean emailVerified, boolean merchantApproved,String currency) {}
    public record CustomerRelation(Long customerId, String name, boolean emailVerified, boolean merchantApproved, Instant approvedAt) {}
}
