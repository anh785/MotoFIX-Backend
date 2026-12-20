package com.nhom6.motofix.repository;

import com.nhom6.motofix.entity.VoiceCall;
import com.nhom6.motofix.enums.VoiceCallStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface VoiceCallRepository extends JpaRepository<VoiceCall, UUID> {

    @Query("""
            SELECT vc FROM VoiceCall vc
            JOIN FETCH vc.booking b
            JOIN FETCH vc.caller c
            JOIN FETCH vc.callee e
            WHERE b.id = :bookingId AND vc.status IN :statuses
            ORDER BY vc.startedAt DESC
            """)
    List<VoiceCall> findByBookingIdAndStatusIn(
            @Param("bookingId") UUID bookingId,
            @Param("statuses") Collection<VoiceCallStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT vc FROM VoiceCall vc
            JOIN FETCH vc.booking b
            JOIN FETCH vc.caller c
            JOIN FETCH vc.callee e
            WHERE b.id = :bookingId AND vc.status IN :statuses
            ORDER BY vc.startedAt DESC
            """)
    List<VoiceCall> findByBookingIdAndStatusInWithLock(
            @Param("bookingId") UUID bookingId,
            @Param("statuses") Collection<VoiceCallStatus> statuses);

    @Query("""
            SELECT COUNT(vc) > 0 FROM VoiceCall vc
            WHERE (vc.caller.id = :userId OR vc.callee.id = :userId)
              AND vc.status IN :statuses
            """)
    boolean existsByUserAndStatusIn(
            @Param("userId") UUID userId,
            @Param("statuses") Collection<VoiceCallStatus> statuses);

    @Query("""
            SELECT vc FROM VoiceCall vc
            JOIN FETCH vc.booking b
            JOIN FETCH vc.caller c
            JOIN FETCH vc.callee e
            WHERE (c.id = :userId OR e.id = :userId)
              AND vc.status IN :statuses
            """)
    List<VoiceCall> findActiveByUserId(
            @Param("userId") UUID userId,
            @Param("statuses") Collection<VoiceCallStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT vc FROM VoiceCall vc
            JOIN FETCH vc.booking b
            JOIN FETCH vc.caller c
            JOIN FETCH vc.callee e
            WHERE vc.id = :callId AND b.id = :bookingId
            """)
    Optional<VoiceCall> findByIdAndBookingIdWithLock(
            @Param("callId") UUID callId,
            @Param("bookingId") UUID bookingId);

    @Query("""
            SELECT vc FROM VoiceCall vc
            JOIN FETCH vc.booking b
            JOIN FETCH vc.caller c
            JOIN FETCH vc.callee e
            WHERE vc.status = :status AND vc.startedAt <= :cutoff
            """)
    List<VoiceCall> findExpiredByStatusAndStartedAtBefore(
            @Param("status") VoiceCallStatus status,
            @Param("cutoff") Instant cutoff);
}
