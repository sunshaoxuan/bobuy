package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.Role;
import com.bobbuy.model.Product;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantMultiDrafts.Content;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.OrderLine;
import com.bobbuy.model.OrderStatus;
import com.bobbuy.model.PaymentStatus;
import com.bobbuy.model.DeliveryStatus;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.MerchantScope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.TreeSet;
import java.util.Locale;
import org.springframework.dao.DuplicateKeyException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantOrderDrafts {
    public record Social(String platform, String handle) {}
    public record ProfileInput(UUID id, String alias, String phone, List<String> addresses, List<Social> socials, Profile previous) {}
    public record Profile(UUID id, String alias, Long accountId, String profileNumber,
                          String phone, List<String> addresses, List<Social> socials) {}
    private record Contacts(String phone, List<String> addresses, List<Social> socials) {}
    private static final Contacts EMPTY = new Contacts(null, List.of(), List.of());
    private static final String PROFILE_SQL = """
        select id,alias,account_id,profile_number,contact_json
        from bb_merchant_customer_profile where merchant_id=?
        """;
    public record Draft(UUID id, long tripId, UUID profileId, Long accountId, boolean bookable, Long orderId,
                        long revision, Content content, boolean tripEntry) {}
    public record Save(Long revision, Content content) {}
    public record Create(UUID id, Long tripId, UUID profileId, Long accountId, String newAlias) {}

    private final JdbcClient db;
    private final ObjectMapper json;
    private final UserRepository users;
    private final OrderWriteCoordinator writers;
    private final BobbuyStore store;
    private final OrderHeaderRepository orders;
    private final ProductRepository products;
    private final MerchantMultiDrafts multiDrafts;

    public MerchantOrderDrafts(JdbcClient db, UserRepository users, OrderWriteCoordinator writers, BobbuyStore store, OrderHeaderRepository orders, ObjectMapper json, ProductRepository products, MerchantMultiDrafts multiDrafts) {
        this.multiDrafts = multiDrafts;
        this.products = products;
        this.json = json;
        this.db = db;
        this.users = users;
        this.writers = writers;
        this.store = store;
        this.orders = orders;
    }

    public List<Profile> profiles() {
        return db.sql(PROFILE_SQL + " order by created_at desc,profile_number desc")
            .param(owner()).query(this::readProfile).list();
    }

    private Profile readProfile(ResultSet row, int index) throws SQLException {
        String value = row.getString("contact_json");
        try {
            Contacts contacts = value == null ? EMPTY : json.readValue(value, Contacts.class);
            return new Profile(row.getObject("id", UUID.class), row.getString("alias"),
                row.getObject("account_id", Long.class), String.format(Locale.ROOT, "C%06d", row.getLong("profile_number")),
                contacts.phone(), contacts.addresses(), contacts.socials());
        } catch (JsonProcessingException ex) {
            throw new SQLException("Invalid merchant profile contacts");
        }
    }

    public List<Draft> drafts() {
        long merchant = owner();
        return db.sql("""
            select d.id,d.trip_id,d.profile_id,d.account_id,t.status,t.delivery_date,d.order_id,d.revision,d.content_json,d.trip_entry
            from bb_merchant_order_draft d join bb_trip t on t.id=d.trip_id
            where d.merchant_id=? and t.agent_id=d.merchant_id order by d.created_at,d.id
            """).param(merchant).query((row,i) -> new Draft(row.getObject(1, UUID.class),row.getLong(2),row.getObject(3, UUID.class),
                row.getObject(4, Long.class), !writers.configuredStop(merchant,row.getLong(2)) && (("PUBLISHED".equals(row.getString(5)) &&
                    !row.getObject(6, LocalDate.class).isBefore(LocalDate.now())) ||
                    (row.getBoolean(10) && "IN_PROGRESS".equals(row.getString(5)))),
                row.getObject(7,Long.class), row.getLong(8), readContent(row.getString(9)), row.getBoolean(10))).list();
    }

    private Content readContent(String text) throws SQLException {
        if (text==null) return null;
        try { return json.readValue(text,Content.class); }
        catch (JsonProcessingException e) { throw new SQLException("Invalid order draft",e); }
    }

    @Transactional
    public Profile createProfile(ProfileInput input) {
        long merchant = owner();
        lockMerchant(merchant);
        return createProfile(merchant, input, false);
    }

    @Transactional
    public Profile updateProfile(UUID id, ProfileInput input) {
        long merchant = owner();
        lockMerchant(merchant);
        if (input.previous() != null && !profile(merchant, id).equals(input.previous())) throw invalid();
        if (input.id() != null && !id.equals(input.id())) throw invalid();
        String alias = required(input.alias(), 120);
        Contacts contacts = contacts(input);
        int changed = db.sql("""
            update bb_merchant_customer_profile set alias=?,contact_json=? where merchant_id=? and id=?
            """).params(alias, encode(contacts), merchant, id).update();
        if (changed != 1) throw forbidden();
        return profile(merchant, id);
    }

    @Transactional
    public Profile link(UUID id, Long accountId) {
        long merchant = owner();
        lockMerchant(merchant);
        Profile current = profile(merchant,id);
        requireAccount(merchant,accountId,true);
        if (!hasOrder(merchant, accountId)) throw forbidden();
        if (Objects.equals(current.accountId(),accountId)) return current;
        if (current.accountId()!=null || db.sql("select count(*) from bb_merchant_customer_profile where merchant_id=? and account_id=?")
                .params(merchant,accountId).query(Integer.class).single()>0) throw invalid();
        db.sql("update bb_merchant_customer_profile set account_id=? where merchant_id=? and id=?").params(accountId,merchant,id).update();
        return profile(merchant, id);
    }

    public void authorizeReceipt(Draft draft) {
        long merchant = owner();
        if (db.sql("""
            select count(*) from bb_merchant_order_draft d join bb_trip t on t.id=d.trip_id
            where d.id=? and d.merchant_id=? and d.trip_id=? and t.agent_id=?
            """).params(draft.id(), merchant, draft.tripId(), merchant).query(Integer.class).single() != 1)
            throw forbidden();
    }

    @Transactional
    public Draft create(Create input) {
        return create(input, false);
    }

    // Only TripCustomers can opt into active procurement, never a request field.
    Draft createForTrip(Create input) {
        if (input.newAlias()!=null) throw invalid();
        return create(input, true);
    }

    private Draft create(Create input, boolean tripEntry) {
        long merchant = owner();
        if (input.id()==null || input.tripId()==null || (input.profileId()!=null?1:0)+(input.accountId()!=null?1:0)+(input.newAlias()!=null?1:0)!=1)
            throw invalid();
        var trip = writers.trip(input.tripId());
        if (!Objects.equals(merchant,trip.getAgentId())) throw forbidden();
        writers.requireLegacyFlow(trip.getId());
        lockMerchant(merchant);
        UUID profileId = input.newAlias() == null ? input.profileId() : input.id();
        if (input.newAlias()!=null && !trip.bookableOn(LocalDate.now())) {
            // A saved draft remains replayable after cancellation; cancelled trips accept no new rows.
            if (drafts().stream().noneMatch(d -> d.id().equals(input.id()))) throw invalid();
        }
        if (input.newAlias()!=null) createProfile(merchant, new ProfileInput(profileId, input.newAlias(), null, null, null, null), true);
        else if (profileId!=null) profile(merchant,profileId);
        else requireAccount(merchant,input.accountId(),false);
        var match = drafts().stream().filter(d -> d.id().equals(input.id())).findFirst();
        if (match.isPresent()) {
            Draft saved = match.get();
            if (tripEntry && !saved.tripEntry() && saved.orderId()==null) throw invalid();
            if (!Objects.equals(saved.tripId(), input.tripId()) || !Objects.equals(saved.profileId(),profileId)
                    || !Objects.equals(saved.accountId(),input.accountId())) throw invalid();
            return saved;
        }
        if (!canSubmit(trip,tripEntry)) throw invalid();
        db.sql("insert into bb_merchant_order_draft(id,merchant_id,trip_id,profile_id,account_id,trip_entry) values (?,?,?,?,?,?)")
            .params(input.id(),merchant,input.tripId(),profileId,input.accountId(),tripEntry).update();
        return new Draft(input.id(),input.tripId(),profileId,input.accountId(),true,null,0,null,tripEntry);
    }

    private boolean canSubmit(com.bobbuy.model.Trip trip, boolean tripEntry) {
        return tripEntry ? TripCustomers.canPlaceOrder(trip) : trip.bookableOn(LocalDate.now());
    }

    @Transactional
    public Draft saveContent(UUID id, Save input) {
        if (input.revision()==null || input.revision()<0 || input.content()==null) throw invalid();
        long merchant = owner();
        var trip = writers.trip(draft(id).tripId());
        if (!Objects.equals(merchant,trip.getAgentId())) throw forbidden();
        writers.requireLegacyFlow(trip.getId());
        lockMerchant(merchant);
        var current = draft(id);
        if (current.orderId()!=null || !canSubmit(trip,current.tripEntry()) || trip.isDeleted()) throw invalid();
        if (current.profileId()!=null) draftCustomer(current.profileId());
        else requireAccount(merchant,current.accountId(),false);
        if (current.revision()!=input.revision()) {
            if (current.revision()==input.revision()+1 && input.content().equals(current.content())) return current;
            throw new MerchantOperations.Conflict();
        }
        multiDrafts.validate(merchant,input.content(),true);
        try {
            if (db.sql("""
                update bb_merchant_order_draft set content_json=?,revision=revision+1
                where id=? and merchant_id=? and revision=? and order_id is null
                """).params(json.writeValueAsString(input.content()),id,merchant,current.revision()).update()!=1)
                throw new MerchantOperations.Conflict();
        } catch (JsonProcessingException ex) { throw invalid(); }
        return draft(id);
    }

    @Transactional
    public OrderHeader submitSaved(UUID id,long revision) {
        return submitItems(id,null,false,revision);
    }

    @Transactional
    public OrderHeader submit(UUID id, String productId, int quantity, double unitPrice) {
        return submit(id, productId, quantity, unitPrice, false);
    }

    OrderHeader submit(UUID id, String productId, int quantity, double unitPrice, boolean tripEntry) {
        return submitItems(id,List.of(new TripCustomers.Item(productId,quantity,unitPrice)),tripEntry,null);
    }

    private OrderHeader submitItems(UUID id,List<TripCustomers.Item> items,boolean tripEntry,Long revision) {
        boolean multi = revision!=null;
        long merchant = owner();
        Draft initial = draft(id);
        var trip = writers.trip(initial.tripId());
        if (!Objects.equals(merchant,trip.getAgentId())) throw forbidden();
        writers.requireLegacyFlow(trip.getId());
        lockMerchant(merchant);
        Draft current = draft(id);
        if (revision!=null ? current.content()==null || revision!=current.revision() : current.content()!=null)
            throw new MerchantOperations.Conflict();
        if (current.orderId()!=null) return orders.findById(current.orderId()).orElseThrow(this::invalid);
        if (revision!=null) {
            tripEntry = current.tripEntry();
            var content = current.content();
            multiDrafts.validate(merchant,content,false);
            if (!"JPY".equals(content.currency()) || !content.fragments().isEmpty()) throw invalid();
            items = content.lines().stream().map(line -> {
                if (line.match()!=MerchantMultiDrafts.Match.MATCHED || line.mode()!=MerchantMultiDrafts.PriceMode.PIECE
                        || line.pricing()!=MerchantMultiDrafts.Pricing.MANUAL || line.unitPrice().stripTrailingZeros().scale()>0)
                    throw invalid();
                return new TripCustomers.Item(line.productId(),line.quantity(),line.unitPrice().doubleValue());
            }).toList();
        }
        if (trip.isDeleted() || !canSubmit(trip,tripEntry) || items==null || items.isEmpty()) throw invalid();
        Long account = current.profileId()==null ? current.accountId() : profile(merchant,current.profileId()).accountId();
        if (account!=null) requireAccount(merchant,account,current.profileId()!=null);
        var ids = new TreeSet<String>();
        for (var item : items) {
            if (item==null || item.productId()==null || item.productId().isBlank() || item.quantity()<1 || item.quantity()>99
                    || item.unitPrice()==null || !Double.isFinite(item.unitPrice()) || item.unitPrice()<0) throw invalid();
            if (multi && (item.unitPrice()<=0 || item.unitPrice()>1_000_000_000 || item.unitPrice()!=Math.rint(item.unitPrice())))
                throw invalid();
            ids.add(item.productId());
        }
        var catalog = new HashMap<String,Product>();
        for (String sku : ids) {
            var product = (multi ? products.lockById(sku) : store.getProduct(sku))
                    .filter(p -> !p.isDeleted() && Objects.equals(p.getMerchantId(),merchant) && MerchantProductLookup.enabled(p))
                    .orElseThrow(this::forbidden);
            if (multi && product.getSale()!=null && !"JPY".equals(product.getSale().currency())) throw invalid();
            catalog.put(sku,product);
        }
        OrderHeader header = new OrderHeader("draft-"+id,account,trip.getId());
        if ((tripEntry || multi) && orders.findByBusinessId(header.getBusinessId()).isPresent()) throw invalid();
        for (int i=0; i<items.size(); i++) {
            var item = items.get(i);
            var product = catalog.get(item.productId());
            String name = product.getName().getOrDefault("ja-JP",product.getName().values().stream().findFirst().orElse(item.productId()));
            OrderLine line = new OrderLine(item.productId(),name,null,item.quantity(),item.unitPrice());
            if (tripEntry || multi) {
                if (product.getSale()!=null) line.setSpec(product.getSale().unit());
                header.setCurrency(product.getCurrency());
                line.setCurrency(product.getCurrency());
            }
            if (revision!=null) {
                var source = current.content().lines().get(i);
                if (!MerchantDraftSubmission.ordinaryPiece(product,source.unit())
                        || product.getSale()!=null && !source.unit().equals(product.getSale().unit())) throw invalid();
                line.setSpec(source.unit());
            }
            OrderProductSnapshot.capture(line,product);
            header.addLine(line);
        }
        header.setMerchantProfileId(current.profileId());
        header.setStatus(OrderStatus.NEW);
        header.setPaymentStatus(PaymentStatus.UNPAID);
        header.setDeliveryStatus(DeliveryStatus.PENDING_DELIVERY);
        OrderHeader saved = store.upsertOrder(header);
        db.sql("update bb_merchant_order_draft set order_id=? where merchant_id=? and id=?").params(saved.getId(),merchant,id).update();
        return saved;
    }

    private Draft draft(UUID id) {
        return drafts().stream().filter(d -> d.id().equals(id)).findFirst().orElseThrow(this::forbidden);
    }

    private Profile createProfile(long merchant, ProfileInput input, boolean quickDraft) {
        UUID id = input.id();
        if (id == null) throw invalid();
        String alias = required(input.alias(), 120);
        Contacts contacts = contacts(input);
        var existing = findProfile(merchant, id);
        if (existing.isPresent()) {
            Profile saved = existing.get();
            // Draft retries only carry the original alias, even after contact details were added.
            if (!alias.equals(saved.alias()) || (!quickDraft && !contacts.equals(
                    new Contacts(saved.phone(), saved.addresses(), saved.socials()))))
                throw invalid();
            return saved;
        }
        try {
            db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias,contact_json) values (?,?,?,?)")
                .params(id, merchant, alias, encode(contacts)).update();
        } catch (DuplicateKeyException ex) {
            throw forbidden();
        }
        return profile(merchant, id);
    }

    private String required(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max
                || value.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        return value.strip();
    }

    private Contacts contacts(ProfileInput input) {
        String phone = input.phone() == null || input.phone().isBlank() ? null : required(input.phone(), 40);
        if (phone != null && !phone.matches("[+]?(?=.*[0-9])[0-9 ()-]+")) throw invalid();
        List<String> addresses = input.addresses() == null ? List.of() : input.addresses();
        List<Social> socials = input.socials() == null ? List.of() : input.socials();
        if (addresses.size() > 20 || socials.size() > 20) throw invalid();
        return new Contacts(phone, addresses.stream().map(address -> required(address, 500)).toList(),
            socials.stream().map(social -> {
                if (social == null) throw invalid();
                return new Social(required(social.platform(), 60), required(social.handle(), 120));
            }).toList());
    }

    private String encode(Contacts contacts) {
        if (contacts.equals(EMPTY)) return null;
        try {
            return json.writeValueAsString(contacts);
        } catch (JsonProcessingException ex) {
            throw invalid();
        }
    }

    private java.util.Optional<Profile> findProfile(long merchant, UUID id) {
        return db.sql(PROFILE_SQL + " and id=?").params(merchant, id).query(this::readProfile).optional();
    }

    private Profile profile(long merchant, UUID id) {
        return findProfile(merchant, id).orElseThrow(this::forbidden);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Long lockDraftCustomer(UUID profileId) {
        long merchant = owner();
        lockMerchant(merchant);
        return draftCustomer(profileId);
    }

    Long draftCustomer(UUID profileId) {
        long merchant = owner();
        Long account = profile(merchant, profileId).accountId();
        if (account != null) requireAccount(merchant, account, true);
        return account;
    }

    private void requireAccount(long merchant, Long account, boolean verified) {
        if (account==null || users.findById(account).filter(user -> user.hasRole(Role.CUSTOMER)
                && (!verified || user.getEmailVerifiedAt()!=null)).isEmpty()) throw forbidden();
        int approved = db.sql("select count(*) from bb_merchant_customer where merchant_id=? and customer_id=? and approved_at is not null")
            .params(merchant,account).query(Integer.class).single();
        if (approved>0) return;
        if (verified || !hasOrder(merchant, account)) throw forbidden();
    }

    private boolean hasOrder(long merchant, long account) {
        return db.sql("select count(*) from bb_order_header o join bb_trip t on t.id=o.trip_id where t.agent_id=? and o.customer_id=?")
                .params(merchant,account).query(Integer.class).single() > 0;
    }

    private void lockMerchant(long merchant) { users.lockById(merchant).orElseThrow(this::forbidden); }

    private long owner() {
        Long id = MerchantScope.current();
        if (id==null) throw forbidden();
        return id;
    }

    private ApiException forbidden() { return new ApiException(ErrorCode.FORBIDDEN,"error.merchant.customer_scope"); }
    private ApiException invalid() { return new ApiException(ErrorCode.INVALID_REQUEST,"error.merchant.draft_invalid"); }
}
