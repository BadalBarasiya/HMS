package com.hotelmanagement.auth.dto;

import com.hotelmanagement.user.User;
import java.util.UUID;

/**
 * What the signed-in user may learn about their own account. Deliberately only these four fields:
 * no password hash, no active flag, no timestamps and no token data. The entity itself is never returned.
 */
public record CurrentUserResponse(UUID id, String name, String email, boolean emailVerified) {

    public static CurrentUserResponse from(User user) {
        return new CurrentUserResponse(user.getId(), user.getName(), user.getEmail(), user.isEmailVerified());
    }
}
