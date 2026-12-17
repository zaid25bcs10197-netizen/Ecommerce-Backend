package com.ecommerce.sbecom.security.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;
import java.util.Set;

@Data
public class SignupRequest {
    @NotBlank
    @Size(min = 1, max = 50)
    private String username;

    private Set<String> roles;
    @NotBlank
    private String password;
    @NotBlank
    @Size(min = 1, max = 50)
    @Email
    private String email;

}
