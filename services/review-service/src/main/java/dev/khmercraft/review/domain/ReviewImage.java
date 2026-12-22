package dev.khmercraft.review.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "review_images")
public class ReviewImage {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "review_id", nullable = false)
    private Review review;

    @Column(nullable = false)
    private String url;

    protected ReviewImage() {
    }

    public ReviewImage(UUID id, Review review, String url) {
        this.id = Objects.requireNonNull(id, "id");
        this.review = Objects.requireNonNull(review, "review");
        this.url = Objects.requireNonNull(url, "url");
    }

    public UUID getId() {
        return id;
    }

    public String getUrl() {
        return url;
    }
}
