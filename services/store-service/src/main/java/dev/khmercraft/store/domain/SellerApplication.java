package dev.khmercraft.store.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "seller_applications")
public class SellerApplication {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "first_name", nullable = false, length = 60)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 60)
    private String lastName;

    @Column(name = "phone_number", nullable = false, length = 30)
    private String phoneNumber;

    @Column(nullable = false, length = 60)
    private String province;

    @Column(name = "primary_category", nullable = false, length = 80)
    private String primaryCategory;

    @Column(nullable = false, length = 20)
    private String status = "SUBMITTED";

    @Column(name = "submitted_at", nullable = false)
    private Instant submittedAt;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @Column(name = "admin_notes", length = 2000)
    private String adminNotes;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SellerApplication() {
    }

    public SellerApplication(
            UUID id,
            UUID userId,
            String firstName,
            String lastName,
            String phoneNumber,
            String province,
            String primaryCategory,
            Instant now) {
        this.id = id;
        this.userId = userId;
        this.firstName = firstName;
        this.lastName = lastName;
        this.phoneNumber = phoneNumber;
        this.province = province;
        this.primaryCategory = primaryCategory;
        this.status = "SUBMITTED";
        this.submittedAt = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void decide(String decision, UUID reviewerId, String rejectionReason, String adminNotes, Instant now) {
        this.status = decision;
        this.reviewedBy = reviewerId;
        this.reviewedAt = now;
        this.rejectionReason = rejectionReason;
        if (adminNotes != null) {
            this.adminNotes = adminNotes;
        }
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public String getProvince() {
        return province;
    }

    public String getPrimaryCategory() {
        return primaryCategory;
    }

    public String getStatus() {
        return status;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public UUID getReviewedBy() {
        return reviewedBy;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public String getAdminNotes() {
        return adminNotes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
