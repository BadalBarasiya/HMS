package com.hotelmanagement.hotel;

import com.hotelmanagement.organization.OrganizationAccessService;
import java.util.UUID;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * The one place that authorizes a hotel request and finds the hotel, so every hotel, room type and room operation
 * checks the same things in the same order.
 *
 * <p><b>Authorization.</b> The acting user comes from the security principal and the organization from the URL. An
 * owner or admin of that organization may proceed; no active membership is a 404 and any other role is a 403
 * (see {@link OrganizationAccessService}). The hotel is then looked up only inside that organization, so a hotel
 * of another organization is a 404 "Hotel not found".
 *
 * <p><b>Locking.</b> Every operation that changes a hotel, its room types or its rooms starts with
 * {@link #lockForWrite}, which takes the hotel row {@code FOR UPDATE} and holds it until the transaction ends.
 * Writes to one hotel therefore run one at a time. That is what makes "no occupied rooms" checks, duplicate
 * name and number checks and status changes reliable without further locks. The lock order is always organization
 * row first (only when creating a hotel), then hotel row. <b>A future check-in or check-out must call
 * {@link #lockForWrite} before reading or changing a room's status</b>, so it cannot interleave with a hotel
 * deactivation or a manual status change. Reads take no lock.
 *
 * <p><b>Bounded wait.</b> Before the hotel row is locked, the transaction's PostgreSQL {@code lock_timeout} is set
 * (default 5 seconds, {@code hotel.lock-timeout}; see {@link HotelLockTimeout}). If the lock cannot be had in time
 * the request fails with {@link HotelBusyException} (503 HOTEL_BUSY) and changes nothing.
 */
@Component
public class HotelLocator {

    private final OrganizationAccessService access;
    private final HotelRepository hotels;
    private final HotelLockTimeout lockTimeout;

    public HotelLocator(OrganizationAccessService access, HotelRepository hotels, HotelLockTimeout lockTimeout) {
        this.access = access;
        this.hotels = hotels;
        this.lockTimeout = lockTimeout;
    }

    /** For reads: authorizes and finds the hotel without locking it. */
    public Hotel forRead(UUID actorId, UUID organizationId, UUID hotelId) {
        access.requireHotelManager(actorId, organizationId);
        return hotels.findByIdAndOrganizationId(hotelId, organizationId).orElseThrow(HotelLocator::notFound);
    }

    /**
     * For writes: authorizes, then locks the hotel row (waiting at most the configured lock timeout). With {@code requireActive}, an inactive hotel is refused
     * with 409 HOTEL_INACTIVE (rooms and room types of an inactive hotel are read-only).
     */
    public Hotel lockForWrite(UUID actorId, UUID organizationId, UUID hotelId, boolean requireActive) {
        access.requireHotelManager(actorId, organizationId);
        lockTimeout.applyToCurrentTransaction();
        Hotel hotel;
        try {
            hotel = hotels.findByIdAndOrganizationIdForUpdate(hotelId, organizationId)
                    .orElseThrow(HotelLocator::notFound);
        } catch (PessimisticLockingFailureException e) {
            // Lock wait timed out (or this request lost a deadlock): nothing was changed, the client may retry.
            throw new HotelBusyException(e);
        }
        if (requireActive && !hotel.isActive()) {
            throw HotelConflictException.hotelInactive();
        }
        return hotel;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Hotel not found");
    }
}
