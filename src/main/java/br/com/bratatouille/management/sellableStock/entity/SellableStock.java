package br.com.bratatouille.management.sellableStock.entity;

import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.common.util.MoneyUtils;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;

@Entity
@Table(
        name = "sellable_stocks",
        uniqueConstraints = @UniqueConstraint(name = "uk_sellable_stock_item", columnNames = "item_id")
)
public class SellableStock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(optional = false)
    @JoinColumn(name = "item_id", nullable = false)
    private Item item;

    @Column(nullable = false)
    private Boolean infinite;

    @Column(nullable = false)
    private Boolean active;

    @Column(precision = 19, scale = 6)
    private BigDecimal pricePf;

    @Column(precision = 19, scale = 6)
    private BigDecimal pricePj;

    @Column(name = "image_url", length = 2048)
    private String imageUrl;

    @Column(name = "image_url_secondary", length = 2048)
    private String imageUrlSecondary;

    @Column(name = "image_alt", length = 255)
    private String imageAlt;

    protected SellableStock() {
    }

    private SellableStock(
            Item item,
            Boolean infinite,
            Boolean active,
            BigDecimal pricePf,
            BigDecimal pricePj
    ) {
        validate(item, infinite, active);

        this.item = item;
        this.infinite = infinite;
        this.active = active;
        this.pricePf = normalizeMoney(pricePf);
        this.pricePj = normalizeMoney(pricePj);
    }

    public static SellableStock create(Item item, Boolean infinite, Boolean active) {
        return new SellableStock(item, infinite, active, null, null);
    }

    public static SellableStock create(
            Item item,
            Boolean infinite,
            Boolean active,
            BigDecimal pricePf,
            BigDecimal pricePj
    ) {
        return new SellableStock(item, infinite, active, pricePf, pricePj);
    }

    public void update(Boolean infinite, Boolean active) {
        update(infinite, active, null, null);
    }

    public void update(
            Boolean infinite,
            Boolean active,
            BigDecimal pricePf,
            BigDecimal pricePj
    ) {
        validate(this.item, infinite, active);

        this.infinite = infinite;
        this.active = active;
        this.pricePf = normalizeMoney(pricePf);
        this.pricePj = normalizeMoney(pricePj);
    }

    /**
     * Replaces the product image references with already-merged values
     * (the keep/clear/set merge lives in the service, following the same
     * convention as item prices). Null means "no image". A non-null URL
     * must be a syntactically valid http(s) URL within the column length;
     * violations raise IllegalArgumentException, surfaced as HTTP 422.
     */
    public void changeImage(String imageUrl, String imageUrlSecondary, String imageAlt) {
        validateImageUrl(imageUrl, "imageUrl");
        validateImageUrl(imageUrlSecondary, "imageUrlSecondary");

        if (imageAlt != null && imageAlt.length() > 255) {
            throw new IllegalArgumentException("imageAlt must have at most 255 characters");
        }

        this.imageUrl = imageUrl;
        this.imageUrlSecondary = imageUrlSecondary;
        this.imageAlt = imageAlt;
    }

    private static void validateImageUrl(String imageUrl, String field) {
        if (imageUrl == null) {
            return;
        }

        if (imageUrl.length() > 2048) {
            throw new IllegalArgumentException(field + " must have at most 2048 characters");
        }

        try {
            URI uri = new URI(imageUrl);
            String scheme = uri.getScheme();
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new IllegalArgumentException(field + " must be an http or https URL");
            }
            if (uri.getHost() == null) {
                throw new IllegalArgumentException(field + " must be a valid URL with a host");
            }
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(field + " must be a valid URL");
        }
    }

    private static void validate(Item item, Boolean infinite, Boolean active) {
        if (item == null) {
            throw new IllegalArgumentException("item is required");
        }

        if (infinite == null) {
            throw new IllegalArgumentException("infinite is required");
        }

        if (active == null) {
            throw new IllegalArgumentException("active is required");
        }
    }

    private static BigDecimal normalizeMoney(BigDecimal value) {
        return value == null ? null : MoneyUtils.normalize(value);
    }

    public Long getId() {
        return id;
    }

    public Item getItem() {
        return item;
    }

    public Boolean getInfinite() {
        return infinite;
    }

    public Boolean getActive() {
        return active;
    }


    public BigDecimal getPricePf() {
        return pricePf;
    }

    public BigDecimal getPricePj() {
        return pricePj;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public String getImageUrlSecondary() {
        return imageUrlSecondary;
    }

    public String getImageAlt() {
        return imageAlt;
    }
}
