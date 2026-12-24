package com.hotelmanagement.hotel;

/**
 * The hotel row could not be locked in time because another request is changing the same hotel. Mapped to 503 with
 * the code HOTEL_BUSY; the request changed nothing and can simply be repeated. The message is fixed text: nothing
 * from the database (SQL, lock names, stack traces) is ever put in the response.
 */
public class HotelBusyException extends RuntimeException {

    public static final String CODE = "HOTEL_BUSY";

    public HotelBusyException(Throwable cause) {
        super("This hotel is being changed by someone else. Try again in a moment.", cause);
    }
}
