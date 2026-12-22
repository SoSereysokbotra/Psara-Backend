package dev.khmercraft.support.domain;

/**
 * Who wrote a case message. {@code SELLER}, {@code ADMIN} and {@code SUPPORT} are the legacy roles;
 * {@code BUYER} is new with buyer cases (feature 67, Q-108). P12 writes no {@code SUPPORT} message, but a
 * migrated one keeps it.
 */
public enum SenderRole {
    SELLER, ADMIN, SUPPORT, BUYER
}
