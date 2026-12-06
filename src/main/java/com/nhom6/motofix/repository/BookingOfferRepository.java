package com.nhom6.motofix.repository;

import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.OfferStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BookingOfferRepository extends JpaRepository<BookingOffer, UUID> {
    List<BookingOffer> findByProvider_IdAndStatus(UUID providerId, OfferStatus status);

    Optional<BookingOffer> findByIdAndProvider_Id(UUID id, UUID providerId);

    @Query("""
        SELECT o FROM BookingOffer o
        JOIN FETCH o.booking b LEFT JOIN FETCH b.media LEFT JOIN FETCH b.customer
        WHERE o.id = :id AND o.provider.id = :providerId
          AND o.status = com.nhom6.motofix.enums.OfferStatus.ACCEPTED
          AND b.status = com.nhom6.motofix.enums.BookingStatus.SEARCHING
          AND b.provider IS NULL
        """)
    Optional<BookingOffer> findAcceptedDetailsForProvider(@Param("id") UUID id, @Param("providerId") UUID providerId);

    @Query("""
        SELECT o FROM BookingOffer o
        JOIN FETCH o.booking b LEFT JOIN FETCH b.media LEFT JOIN FETCH b.customer
        WHERE o.id = :id AND o.provider.id = :providerId
          AND o.status = com.nhom6.motofix.enums.OfferStatus.PENDING
          AND o.expiresAt > :now
          AND b.status = com.nhom6.motofix.enums.BookingStatus.SEARCHING
          AND b.provider IS NULL
        """)
    Optional<BookingOffer> findPendingDetailsForProvider(@Param("id") UUID id, @Param("providerId") UUID providerId,
                                                       @Param("now") Instant now);

    @Query("SELECT o.booking.id FROM BookingOffer o WHERE o.id = :id AND o.provider.id = :providerId")
    Optional<UUID> findBookingIdForProviderOffer(@Param("id") UUID id, @Param("providerId") UUID providerId);

    @Query("SELECT o.booking.id FROM BookingOffer o WHERE o.id = :id")
    Optional<UUID> findBookingIdForOffer(@Param("id") UUID id);

    @Query("SELECT o.provider.id FROM BookingOffer o WHERE o.id = :id")
    Optional<UUID> findProviderIdForOffer(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM BookingOffer o WHERE o.id = :id AND o.provider.id = :providerId")
    Optional<BookingOffer> findByIdAndProvider_IdWithLock(@Param("id") UUID id, @Param("providerId") UUID providerId);

    @Query("SELECT COUNT(DISTINCT o.provider.id) FROM BookingOffer o WHERE o.booking.id = :bookingId")
    long countDistinctProvidersByBookingId(@Param("bookingId") UUID bookingId);

    List<BookingOffer> findByBookingId(UUID bookingId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM BookingOffer o WHERE o.booking.id = :bookingId AND o.provider.id IN :providerIds ORDER BY o.id")
    List<BookingOffer> findHistoryWithLock(@Param("bookingId") UUID bookingId,
                                         @Param("providerIds") Collection<UUID> providerIds);

    @Query("""
        SELECT COUNT(o) > 0 FROM BookingOffer o JOIN o.provider p JOIN p.user u
        WHERE o.booking.id = :bookingId AND o.status = com.nhom6.motofix.enums.OfferStatus.ACCEPTED
          AND p.isActive = TRUE AND p.approvalStatus = com.nhom6.motofix.enums.ApprovalStatus.APPROVED
          AND u.status = 'active' AND (u.currentRole IS NULL OR u.currentRole = 'PROVIDER')
          AND NOT EXISTS (SELECT b.id FROM Booking b WHERE b.provider.id = p.id AND b.status IN :providerStatuses)
          AND NOT EXISTS (SELECT b.id FROM Booking b WHERE b.customer.id = u.id AND b.status IN :customerStatuses)
        """)
    boolean hasSelectableAcceptedOffers(@Param("bookingId") UUID bookingId,
                                        @Param("providerStatuses") Collection<BookingStatus> providerStatuses,
                                        @Param("customerStatuses") Collection<BookingStatus> customerStatuses);

    // Recheck status and deadline atomically after waiting for a concurrent reset/accept.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE BookingOffer o SET o.status = com.nhom6.motofix.enums.OfferStatus.EXPIRED "
            + "WHERE o.id = :id AND o.status = com.nhom6.motofix.enums.OfferStatus.PENDING AND o.expiresAt <= :now")
    int expirePendingIfDue(@Param("id") UUID id, @Param("now") Instant now);

    @Query("""
        SELECT o FROM BookingOffer o
        JOIN FETCH o.provider p
        JOIN FETCH p.user u
        WHERE o.booking.id = :bookingId AND o.status = :status
        ORDER BY o.createdAt DESC
        """)
    List<BookingOffer> findByBookingIdAndStatusWithProvider(
            @Param("bookingId") UUID bookingId,
            @Param("status") OfferStatus status);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        UPDATE BookingOffer o SET o.status = :expiredStatus
        WHERE o.booking.id = :bookingId
          AND o.id <> :selectedOfferId
          AND o.status IN (:activeStatuses)
        """)
    int expireRemainingOffers(
            @Param("bookingId") UUID bookingId,
            @Param("selectedOfferId") UUID selectedOfferId,
            @Param("expiredStatus") OfferStatus expiredStatus,
            @Param("activeStatuses") List<OfferStatus> activeStatuses);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        UPDATE BookingOffer o SET o.status = :expiredStatus
        WHERE o.booking.id = :bookingId
          AND o.status IN (:activeStatuses)
        """)
    int expireAllOffersForBooking(
            @Param("bookingId") UUID bookingId,
            @Param("expiredStatus") OfferStatus expiredStatus,
            @Param("activeStatuses") List<OfferStatus> activeStatuses);

    // Set status cho các offers hết hạn
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        UPDATE BookingOffer o SET o.status = :to
        WHERE o.status = :from AND o.expiresAt < :now
        """)
    int expireOffers(@Param("from") OfferStatus from,
                     @Param("to") OfferStatus to,
                     @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        UPDATE BookingOffer o SET o.status = :expiredStatus
        WHERE o.provider.id = :providerId
          AND o.status IN (:activeOfferStatuses)
          AND o.booking.id IN (SELECT b.id FROM Booking b WHERE b.status = :searchingStatus)
        """)
    int expireOffersForProvider(
            @Param("providerId") UUID providerId,
            @Param("expiredStatus") OfferStatus expiredStatus,
            @Param("activeOfferStatuses") Collection<OfferStatus> activeOfferStatuses,
            @Param("searchingStatus") BookingStatus searchingStatus);

    @Query("""
        SELECT o FROM BookingOffer o
        JOIN FETCH o.booking b
        JOIN FETCH o.provider p
        WHERE o.provider.id = :providerId
          AND o.status IN (:activeOfferStatuses)
          AND b.status = :searchingStatus
        """)
    List<BookingOffer> findWaitingOffersForProvider(
            @Param("providerId") UUID providerId,
            @Param("activeOfferStatuses") Collection<OfferStatus> activeOfferStatuses,
            @Param("searchingStatus") BookingStatus searchingStatus);

    @Query("SELECT CASE WHEN COUNT(o) > 0 THEN TRUE ELSE FALSE END FROM BookingOffer o WHERE o.booking.id = :bookingId AND o.status = 'PENDING' AND o.expiresAt > :now")
    boolean hasActivePendingOffers(@Param("bookingId") UUID bookingId, @Param("now") Instant now);

    @Query("""
        SELECT o FROM BookingOffer o
        JOIN FETCH o.provider p
        WHERE o.booking.id = :bookingId
          AND o.status = 'ACCEPTED'
        """)
    List<BookingOffer> findAcceptedOffersWithProvider(@Param("bookingId") UUID bookingId);

    @Query("""
        SELECT o FROM BookingOffer o
        JOIN FETCH o.booking b
        LEFT JOIN FETCH b.media
        LEFT JOIN FETCH b.customer
        WHERE o.provider.id = :providerId
          AND b.status = :searchingStatus
          AND o.status = com.nhom6.motofix.enums.OfferStatus.PENDING
          AND o.expiresAt > :now
          AND b.provider IS NULL
        ORDER BY o.createdAt DESC
        """)
    List<BookingOffer> findPendingIncomingOffersForProvider(
            @Param("providerId") UUID providerId,
            @Param("now") Instant now,
            @Param("searchingStatus") BookingStatus searchingStatus);

    @Query("""
        SELECT o FROM BookingOffer o
        JOIN FETCH o.booking b
        LEFT JOIN FETCH b.media
        LEFT JOIN FETCH b.customer
        WHERE o.provider.id = :providerId
          AND b.status = :searchingStatus
          AND o.status = com.nhom6.motofix.enums.OfferStatus.ACCEPTED
          AND b.provider IS NULL
        ORDER BY o.createdAt DESC
        """)
    List<BookingOffer> findAcceptedOffersForProvider(
            @Param("providerId") UUID providerId,
            @Param("searchingStatus") BookingStatus searchingStatus);

    @Query("""
        SELECT o.provider.id, COUNT(o)
        FROM BookingOffer o
        WHERE o.provider.id IN :providerIds
          AND o.status = com.nhom6.motofix.enums.OfferStatus.PENDING
          AND o.expiresAt > :now
          AND o.booking.status = com.nhom6.motofix.enums.BookingStatus.SEARCHING
        GROUP BY o.provider.id
        """)
    List<Object[]> countActivePendingOffersByProviderIds(
            @Param("providerIds") Collection<UUID> providerIds,
            @Param("now") Instant now);

    @Query("""
        SELECT o FROM BookingOffer o
        JOIN FETCH o.booking b
        JOIN FETCH o.provider p
        WHERE o.status = :status AND o.expiresAt <= :now
        ORDER BY o.id
        """)
    List<BookingOffer> findExpiredPendingOffers(
            @Param("status") OfferStatus status,
            @Param("now") Instant now);

    @Query("""
        SELECT o FROM BookingOffer o
        JOIN FETCH o.provider p
        WHERE o.booking.id = :bookingId
          AND o.status IN (:statuses)
        """)
    List<BookingOffer> findActiveOffersByBookingId(
            @Param("bookingId") UUID bookingId,
            @Param("statuses") Collection<OfferStatus> statuses);
}
