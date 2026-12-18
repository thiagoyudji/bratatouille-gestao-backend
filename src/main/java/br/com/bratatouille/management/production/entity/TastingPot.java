package br.com.bratatouille.management.production.entity;

import br.com.bratatouille.management.production.domain.TastingPotStatus;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * A tasting pot (pote de degustação): an extra pot from a production batch
 * that the kitchen hands out so a prospective customer can taste the
 * product. It carries no sale value and is deliberately disconnected from
 * stock, lots, sales and money — this record only tracks where the pot
 * went and whether the destination became a customer.
 *
 * One row exists per destination. A production starts with a single row
 * holding the launched total; {@link #splitOff(int)} shrinks that row when
 * part of it goes to another destination (a new row is created by the
 * service), so the sum of a production's rows always equals the total
 * launched for it.
 */
@Entity
@Table(name = "tasting_pots")
public class TastingPot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "production_id", nullable = false)
    private Production production;

    @Column(nullable = false)
    private int quantity;

    @Column(length = 255)
    private String destination;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TastingPotStatus status;

    @Column(columnDefinition = "TEXT")
    private String note;

    @CreationTimestamp
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;

    protected TastingPot() {
    }

    private TastingPot(Production production, int quantity, String destination, String note) {
        validateProductionAndQuantity(production, quantity);

        this.production = production;
        this.quantity = quantity;
        this.destination = normalize(destination);
        this.status = TastingPotStatus.AGUARDANDO;
        this.note = normalize(note);
    }

    /** The single record created at production launch, with the launched total. */
    public static TastingPot create(Production production, int quantity) {
        return new TastingPot(production, quantity, null, null);
    }

    /** A record created when part of another record goes to a destination. */
    public static TastingPot createForDestination(
            Production production, int quantity, String destination, String note
    ) {
        return new TastingPot(production, quantity, destination, note);
    }

    /** Full replacement of the tracking fields, as the partners edit them. */
    public void update(String destination, TastingPotStatus status, String note) {
        if (status == null) {
            throw new IllegalArgumentException("status is required");
        }

        this.destination = normalize(destination);
        this.status = status;
        this.note = normalize(note);
    }

    /**
     * Takes {@code distributedQuantity} pots out of this record so they can
     * be registered under another destination. The remainder stays here, so
     * the production total never changes.
     */
    public void splitOff(int distributedQuantity) {
        if (distributedQuantity <= 0) {
            throw new IllegalArgumentException("distributed quantity must be greater than zero");
        }

        if (distributedQuantity >= quantity) {
            throw new IllegalArgumentException(
                    "distributed quantity must be lower than the record quantity; "
                            + "edit the record itself to send all of it to one destination");
        }

        this.quantity -= distributedQuantity;
    }

    private static void validateProductionAndQuantity(Production production, int quantity) {
        if (production == null) {
            throw new IllegalArgumentException("production is required");
        }

        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be greater than zero");
        }
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        return value.trim();
    }

    public Long getId() {
        return id;
    }

    public Production getProduction() {
        return production;
    }

    public int getQuantity() {
        return quantity;
    }

    public String getDestination() {
        return destination;
    }

    public TastingPotStatus getStatus() {
        return status;
    }

    public String getNote() {
        return note;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
