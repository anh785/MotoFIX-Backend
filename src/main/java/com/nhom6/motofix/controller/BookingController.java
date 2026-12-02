package com.nhom6.motofix.controller;

import com.nhom6.motofix.dto.request.AcceptOfferRequest;
import com.nhom6.motofix.dto.request.CancelBookingRequest;
import com.nhom6.motofix.dto.request.ConfirmPaymentRequest;
import com.nhom6.motofix.dto.request.CreateBookingRequest;
import com.nhom6.motofix.dto.request.CreateQuoteRequest;
import com.nhom6.motofix.dto.request.CreateReviewRequest;
import com.nhom6.motofix.dto.request.DeclineOfferRequest;
import com.nhom6.motofix.dto.request.SearchRoundRequest;
import com.nhom6.motofix.dto.respond.BookingOfferSummaryResponse;
import com.nhom6.motofix.dto.respond.BookingProviderLocationResponse;
import com.nhom6.motofix.dto.respond.BookingResponse;
import com.nhom6.motofix.dto.respond.BookingRouteResponse;
import com.nhom6.motofix.dto.respond.OfferResultResponse;
import com.nhom6.motofix.dto.respond.QuoteResponse;
import com.nhom6.motofix.dto.respond.ReviewResponse;
import com.nhom6.motofix.dto.respond.SearchRoundResponse;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.service.BookingService;
import com.nhom6.motofix.service.OfferService;
import com.nhom6.motofix.service.QuoteService;
import com.nhom6.motofix.service.ReviewService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/bookings")
@RequiredArgsConstructor
public class BookingController {
    private final BookingService bookingService;
    private final OfferService offerService;
    private final QuoteService quoteService;
    private final ReviewService reviewService;

    @PostMapping
    public ResponseEntity<BookingResponse> createBooking(
            @Valid @RequestBody CreateBookingRequest request,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(bookingService.createBooking(request, user.getId()));
    }

    /**
     * API đọc thông tin đơn cứu hộ đang mở (active booking) để khôi phục trạng thái sau F5.
     * GET /api/bookings/active
     */
    @GetMapping("/active")
    public ResponseEntity<BookingResponse> getActiveBooking(
            @AuthenticationPrincipal User user
    ) {
        BookingResponse response = bookingService.getActiveBooking(user.getId());
        if (response == null) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(response);
    }

    /**
     * API xem chi tiết một đơn cứu hộ theo ID.
     * GET /api/bookings/{id}
     */
    @GetMapping("/{id}")
    public ResponseEntity<BookingResponse> getBookingById(
            @PathVariable UUID id,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.getBookingById(id, user));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('CUSTOMER', 'USER')")
    public ResponseEntity<Page<BookingResponse>> getCustomerBookings(
            @AuthenticationPrincipal User user,
            @RequestParam(required = false) BookingStatus status,
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(bookingService.getCustomerBookings(user.getId(), status, pageable));
    }

    @PostMapping("/{offerId}/offer/accept")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<OfferResultResponse> acceptOffer(
            @PathVariable UUID offerId,
            @Valid @RequestBody AcceptOfferRequest request,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity
                .status(HttpStatus.OK)
                .body(offerService.accept(offerId, request, user));
    }

    @PostMapping("/{offerId}/offer/reject")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<OfferResultResponse> rejectOffer(
            @PathVariable UUID offerId,
            @Valid @RequestBody DeclineOfferRequest request,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity
                .status(HttpStatus.OK)
                .body(offerService.reject(offerId, request, user));
    }

    @GetMapping("/{id}/offers")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'USER')")
    public ResponseEntity<List<BookingOfferSummaryResponse>> getOffers(
            @PathVariable UUID id,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.getAcceptedOffers(id, user.getId()));
    }

    @PostMapping("/{id}/offers/{offerId}/select")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'USER')")
    public ResponseEntity<BookingResponse> selectOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.selectOffer(id, offerId, user.getId()));
    }

    /**
     * API kích hoạt vòng tìm lại mở rộng bán kính (3 km -> 6 km -> 10 km).
     * POST /api/bookings/{id}/search-rounds
     */
    @PostMapping("/{id}/search-rounds")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'USER')")
    public ResponseEntity<SearchRoundResponse> triggerSearchRound(
            @PathVariable UUID id,
            @RequestBody(required = false) SearchRoundRequest request,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.triggerSearchRound(id, request, user));
    }

    @PatchMapping("/{id}/en-route")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<BookingResponse> confirmEnRoute(
            @PathVariable UUID id,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.confirmEnRoute(id, user));
    }

    @PatchMapping("/{id}/arrived")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<BookingResponse> confirmArrived(
            @PathVariable UUID id,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.confirmArrived(id, user));
    }

    @GetMapping("/{id}/provider-location")
    public ResponseEntity<BookingProviderLocationResponse> getProviderLocation(
            @PathVariable UUID id,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.getProviderLocation(id, user));
    }

    @GetMapping("/{id}/route")
    public ResponseEntity<BookingRouteResponse> getBookingRoute(
            @PathVariable UUID id,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.getBookingRoute(id, user));
    }

    /**
     * API 1: PROVIDER xác nhận đã hoàn thành việc sửa chữa xe.
     * PATCH /api/bookings/{id}/complete
     */
    @PatchMapping("/{id}/complete")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<BookingResponse> completeBooking(
            @PathVariable UUID id,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.completeBooking(id, user));
    }

    /**
     * API 2: PROVIDER xác nhận đã nhận thanh toán từ khách hàng.
     * PATCH /api/bookings/{id}/payment/confirm
     */
    @PatchMapping("/{id}/payment/confirm")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<BookingResponse> confirmPayment(
            @PathVariable UUID id,
            @Valid @RequestBody ConfirmPaymentRequest request,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.confirmPayment(id, request, user));
    }

    /**
     * API 3: CUSTOMER đánh giá thợ sau khi đơn đã COMPLETED.
     * POST /api/bookings/{id}/review
     */
    @PostMapping("/{id}/review")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'USER')")
    public ResponseEntity<ReviewResponse> createReview(
            @PathVariable UUID id,
            @Valid @RequestBody CreateReviewRequest request,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(reviewService.createReview(id, request, user));
    }

    @PostMapping("/{id}/quotes")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<QuoteResponse> createInitialQuote(
            @PathVariable UUID id,
            @Valid @RequestBody CreateQuoteRequest request,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(quoteService.createInitialQuote(id, request, user));
    }

    /**
     * API 1: CUSTOMER chấp nhận báo giá chẩn đoán.
     * POST /api/bookings/{id}/quotes/{quoteId}/accept
     */
    @PostMapping("/{id}/quotes/{quoteId}/accept")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'USER')")
    public ResponseEntity<QuoteResponse> acceptQuote(
            @PathVariable UUID id,
            @PathVariable UUID quoteId,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(quoteService.acceptQuote(id, quoteId, user));
    }

    /**
     * API 2: CUSTOMER hoặc PROVIDER hủy đơn đặt sửa chữa.
     * POST /api/bookings/{id}/cancel
     */
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'USER', 'PROVIDER')")
    public ResponseEntity<BookingResponse> cancelBooking(
            @PathVariable UUID id,
            @RequestBody(required = false) CancelBookingRequest request,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(bookingService.cancelBooking(id, request, user));
    }

    /**
     * API: PROVIDER gửi báo giá chẩn đoán đã điều chỉnh (version mới).
     * POST /api/bookings/{id}/quotes/revise
     * Backend tự xác định quote cần xử lý theo trạng thái database.
     */
    @PostMapping("/{id}/quotes/revise")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<QuoteResponse> reviseQuote(
            @PathVariable UUID id,
            @Valid @RequestBody CreateQuoteRequest request,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(quoteService.reviseQuote(id, request, user));
    }

    /**
     * API: Xem danh sách các phiên bản chẩn đoán của booking.
     * GET /api/bookings/{id}/quotes
     */
    @GetMapping("/{id}/quotes")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'USER', 'PROVIDER')")
    public ResponseEntity<List<QuoteResponse>> getQuotes(
            @PathVariable UUID id,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(quoteService.getQuotesForBooking(id, user));
    }

    /**
     * API: Xem chi tiết một phiên bản chẩn đoán.
     * GET /api/bookings/{id}/quotes/{quoteId}
     */
    @GetMapping("/{id}/quotes/{quoteId}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'USER', 'PROVIDER')")
    public ResponseEntity<QuoteResponse> getQuoteDetails(
            @PathVariable UUID id,
            @PathVariable UUID quoteId,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(quoteService.getQuoteDetails(id, quoteId, user));
    }

    /**
     * API: PROVIDER hủy phiên bản báo giá PENDING đang chờ duyệt, quay về bản ACCEPTED gần nhất.
     * POST /api/bookings/{id}/quotes/rollback
     */
    @PostMapping("/{id}/quotes/rollback")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<QuoteResponse> rollbackQuote(
            @PathVariable UUID id,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(quoteService.rollbackQuote(id, user));
    }
}
