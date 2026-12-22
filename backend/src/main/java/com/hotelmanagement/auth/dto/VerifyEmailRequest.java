package com.hotelmanagement.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record VerifyEmailRequest(

        @NotBlank(message = "Token is required")
        @Size(max = 200, message = "Token is too long")
        String token

) {}
