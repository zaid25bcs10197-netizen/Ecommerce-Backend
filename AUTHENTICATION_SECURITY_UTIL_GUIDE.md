# Complete Architecture & Implementation Guide: Authentication, Spring Security & Util Layer

> **Project:** `sb-ecom` (E-Commerce Backend REST API)  
> **Framework:** Spring Boot 3.x, Spring Security 6.x, Java 21, JJWT, PostgreSQL / H2  

---

## Table of Contents
1. [High-Level Architectural Overview](#1-high-level-architectural-overview)
2. [What Happens Behind the Scenes in Spring Security](#2-what-happens-behind-the-scenes-in-spring-security)
3. [End-to-End Request Lifecycles & Flowcharts](#3-end-to-end-request-lifecycles--flowcharts)
   - [Flow 1: User Registration (`/api/auth/signup`)](#flow-1-user-registration-apiauthsignup)
   - [Flow 2: User Sign-In & Cookie Issuance (`/api/auth/signin`)](#flow-2-user-sign-in--cookie-issuance-apiauthsignin)
   - [Flow 3: Authenticated Request Execution (Protected APIs)](#flow-3-authenticated-request-execution-protected-apis)
   - [Flow 4: Sign-Out & Cookie Clearance (`/api/auth/signout`)](#flow-4-sign-out--cookie-clearance-apiauthsignout)
4. [Deep Dive: Security Configuration & Filter Chain](#4-deep-dive-security-configuration--filter-chain)
   - [`WebSecurityConfig.java`](#websecurityconfigjava)
5. [Deep Dive: JWT Subsystem (`com.ecommerce.sbecom.security.jwt`)](#5-deep-dive-jwt-subsystem-comecommercesbecomsecurityjwt)
   - [`JwtUtils.java`](#jwtutilsjava)
   - [`AuthTokenFilter.java`](#authtokenfilterjava)
   - [`AuthEntryPointJwt.java`](#authentrypointjwtjava)
6. [Deep Dive: User Details & Service Layer (`com.ecommerce.sbecom.security.services`)](#6-deep-dive-user-details--service-layer-comecommercesbecomsecurityservices)
   - [`UserDetailsImpl.java`](#userdetailsimpljava)
   - [`UserDetailsServiceImpl.java`](#userdetailsserviceimpljava)
7. [Deep Dive: Data Models & DTOs](#7-deep-dive-data-models--dtos)
   - [Models: `User`, `Role`, `AppRole`](#models-user-role-approle)
   - [Requests & Responses: `LoginRequest`, `SignupRequest`, `UserInfoResponse`, `MessageResponse`](#requests--responses)
8. [Deep Dive: Authentication Controller (`AuthController.java`)](#8-deep-dive-authentication-controller-authcontrollerjava)
9. [Deep Dive: Util Layer (`com.ecommerce.sbecom.util`)](#9-deep-dive-util-layer-comecommercesbecomutil)
   - [`AuthUtil.java` Complete Analysis](#authutiljava-complete-analysis)
   - [Real-World Business Usage across Cart, Address, and Order Modules](#real-world-business-usage-across-cart-address-and-order-modules)
   - [Behind the Scenes: ThreadLocal, SecurityContext, and Persistence Sync](#behind-the-scenes-threadlocal-securitycontext-and-persistence-sync)
10. [Summary Matrix: Class Responsibilities at a Glance](#10-summary-matrix-class-responsibilities-at-a-glance)

---

## 1. High-Level Architectural Overview

In a modern RESTful e-commerce backend, authentication must be **stateless**. The server does not maintain HTTP sessions in memory; instead, every incoming HTTP request carries identity credentials via a cryptographically signed **JSON Web Token (JWT)** packed inside a secure HTTP Cookie.

```
+----------------------------------------------------------------------------------------------------+
|                                         CLIENT (Browser / Postman)                                 |
+----------------------------------------------------------------------------------------------------+
                                      |                       ^
                                      | 1. HTTP Request       | 7. JSON Response
                                      |    (Cookie / JSON)    |    (Set-Cookie / Data)
                                      v                       |
+----------------------------------------------------------------------------------------------------+
|                                    SERVLET CONTAINER FILTER CHAIN                                  |
|                                                                                                    |
|   +-----------------------+     +-----------------------+     +--------------------------------+   |
|   | Cors / Header Filters | --> |    AuthTokenFilter    | --> | UsernamePasswordAuthentication |   |
|   |                       |     |  (Parses & Validates  |     |             Filter             |   |
|   |                       |     |     JWT from Cookie)  |     |   (Bypassed for stateless JWT) |   |
|   +-----------------------+     +-----------------------+     +--------------------------------+   |
|                                             |                                                      |
|                                             v                                                      |
|                              Populates SecurityContextHolder                                       |
|                               (Authenticated Principal + Roles)                                    |
+----------------------------------------------------------------------------------------------------+
                                              |
                                              v
+----------------------------------------------------------------------------------------------------+
|                                       SPRING MVC DISPATCHER                                        |
+----------------------------------------------------------------------------------------------------+
                   |                                                              |
                   v                                                              v
+------------------------------------+                         +-------------------------------------+
|        AuthController.java         |                         | Protected Controllers & Services    |
| - /api/auth/signup                 |                         | (CartController, OrderController,   |
| - /api/auth/signin                 |                         |  AddressController, etc.)           |
| - /api/auth/signout                |                         +-------------------------------------+
+------------------------------------+                                            |
                   |                                                              v
                   | Uses                                              +---------------------+
                   v                                                   |    AuthUtil.java    |
+------------------------------------+                                 | (Extracts User / ID |
|   AuthenticationManager / DaoAuth  |                                 |  / Email from ctx)  |
| - Matches BCrypt Passwords         |                                 +---------------------+
| - Loads UserDetails via DB         |                                            |
+------------------------------------+                                            v
                                                                       +---------------------+
                                                                       |   PostgreSQL / DB   |
                                                                       +---------------------+
```

---

## 2. What Happens Behind the Scenes in Spring Security

Spring Security operates entirely within the Java Servlet standard filter pipeline using a specialized delegation chain.

### 2.1 The Filter Chain Bridge
1. When a request reaches the servlet container (Tomcat), Spring registers a single top-level filter: `DelegatingFilterProxy`.
2. `DelegatingFilterProxy` locates a Spring bean called `FilterChainProxy` (configured by `@EnableWebSecurity`).
3. `FilterChainProxy` maintains a list of `SecurityFilterChain` beans. In this project, `SecurityFilterChain` is defined in [WebSecurityConfig.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/WebSecurityConfig.java).
4. Spring iterates through individual security filters in a predefined order. Our custom [AuthTokenFilter.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/jwt/AuthTokenFilter.java) is placed **before** `UsernamePasswordAuthenticationFilter`.

### 2.2 SecurityContext & SecurityContextHolder (ThreadLocal)
- `SecurityContextHolder` is the central repository where Spring Security stores details of the currently authenticated principal.
- By default, it uses `MODE_THREADLOCAL`. Each incoming HTTP request is assigned a dedicated thread from Tomcat's worker pool.
- The `SecurityContext` is stored in that thread's local storage (`ThreadLocal<SecurityContext>`).
- Any downstream component—whether it is a Controller, Service, or utility like [AuthUtil.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/util/AuthUtil.java)—can call:
  ```java
  SecurityContextHolder.getContext().getAuthentication();
  ```
  and instantly receive the current user without needing the user identity to be passed through method arguments.
- Because `SessionCreationPolicy.STATELESS` is active, Spring Security **clears** this `ThreadLocal` context at the end of each HTTP request cycle. No session ID is saved on the server.

### 2.3 AuthenticationManager & DaoAuthenticationProvider
When a user attempts to sign in:
1. `AuthenticationManager` is the top-level interface for authentication. Spring's standard implementation is `ProviderManager`.
2. `ProviderManager` consults configured `AuthenticationProvider`s.
3. This application configures `DaoAuthenticationProvider`:
   - It invokes `UserDetailsService.loadUserByUsername(username)` to fetch the user from the database.
   - It retrieves the stored password hash (e.g., `$2a$10$...`).
   - It invokes `PasswordEncoder.matches(rawPassword, encodedPassword)` (using `BCryptPasswordEncoder`).
   - If the passwords match, it constructs an authenticated `Authentication` object holding the principal and granted authorities.
   - If they do not match, it throws a `BadCredentialsException`.

---

## 3. End-to-End Request Lifecycles & Flowcharts

### Flow 1: User Registration (`/api/auth/signup`)

```
Client                   AuthController                UserRepository       RoleRepository       PasswordEncoder
  |                             |                             |                    |                    |
  |--- POST /api/auth/signup -->|                             |                    |                    |
  |    {username, email,        |                             |                    |                    |
  |     password, roles}        |                             |                    |                    |
  |                             |-- existsByUsername()? ----->|                    |                    |
  |                             |<-- false -------------------|                    |                    |
  |                             |-- existsByEmail()? -------->|                    |                    |
  |                             |<-- false -------------------|                    |                    |
  |                             |                                                  |                    |
  |                             |-- encode(password) -------------------------------------------------->|
  |                             |<-- "$2a$10$hashed..." ------------------------------------------------|
  |                             |                                                  |                    |
  |                             |-- findByRoleName(ROLE_USER) -------------------->|                    |
  |                             |<-- Role entity ----------------------------------|                    |
  |                             |                                                  |                    |
  |                             |-- save(User entity) ------->|                    |                    |
  |                             |<-- persisted User ----------|                    |                    |
  |<-- 200 OK MessageResponse --|                             |                    |                    |
```

1. **Client Request**: Sends JSON payload containing `username`, `email`, `password`, and optional `roles`.
2. **Payload Validation**: Jakarta annotations (`@NotBlank`, `@Size`, `@Email`) ensure inputs meet data constraints.
3. **Collision Checks**: The controller checks `userRepository.existsByUsername()` and `existsByEmail()`. Returns `400 Bad Request` if duplicates exist.
4. **Password Hashing**: `passwordEncoder.encode(rawPassword)` runs BCrypt hashing with salt. The plain-text password is never stored or logged.
5. **Role Resolution**: If roles are omitted, the user defaults to `AppRole.ROLE_USER`. If strings (`"admin"`, `"seller"`) are provided, they map to database-backed `Role` entities.
6. **Persistence**: The `User` entity is saved with its associated `Role` set via `userRepository.save(user)`.

---

### Flow 2: User Sign-In & Cookie Issuance (`/api/auth/signin`)

```
Client               AuthController          AuthenticationManager      UserDetailsServiceImpl      JwtUtils
  |                         |                           |                          |                   |
  |-- POST /api/auth/signin>|                           |                          |                   |
  |   {username, password}  |-- authenticate(token) --->|                          |                   |
  |                         |                           |-- loadUserByUsername() ->|                   |
  |                         |                           |<-- UserDetailsImpl ------|                   |
  |                         |                           |                                              |
  |                         |                           |-- BCrypt verify pw       |                   |
  |                         |<-- Authenticated Token ---|                                              |
  |                         |                                                                          |
  |                         |-- SecurityContextHolder.getContext().setAuthentication(auth)             |
  |                         |                                                                          |
  |                         |-- generateJwtCookie(userDetails) --------------------------------------->|
  |                         |<-- ResponseCookie (springBootEcom=<jwt>; Path=/api; Max-Age=24h) --------|
  |                         |                                                                          |
  |<-- 200 OK --------------|                                                                          |
       Set-Cookie: springBootEcom=<token>                                                              |
       Body: { id, username, roles, jwtToken }                                                         |
```

1. **Client Request**: Sends `username` and `password`.
2. **Authentication Invocation**: `authController.authenticateUser()` creates a new unauthenticated `UsernamePasswordAuthenticationToken(username, password)`.
3. **Manager Verification**: `authenticationManager.authenticate(...)` directs this token to `DaoAuthenticationProvider`.
4. **Database Lookup**: `UserDetailsServiceImpl.loadUserByUsername()` reads the record from Postgres and converts it into a `UserDetailsImpl`.
5. **BCrypt Matching**: If valid, an authenticated `Authentication` object is produced. If invalid, `AuthenticationException` is caught and returned as `404 Not Found` with `"Bad credentials"`.
6. **Cookie & Token Creation**:
   - `jwtUtils.generateJwtCookie(userDetails)` generates the compact HMAC-SHA signed JWT string containing `sub: username`, `iat`, and `exp`.
   - Bundles the token into a `ResponseCookie` with name `springBootEcom`, path `/api`, and 24-hour expiration.
7. **Response**: Sets the `Set-Cookie` HTTP header and delivers a `UserInfoResponse` body.

---

### Flow 3: Authenticated Request Execution (Protected APIs)

```
Client                      AuthTokenFilter                 JwtUtils        UserDetailsServiceImpl       Controller / Service
  |                                |                            |                      |                         |
  |-- GET /api/cart/users/cart --->|                            |                      |                         |
  |   Cookie: springBootEcom=<jwt> |                            |                      |                         |
  |                                |-- getJwtFromCookie(req) -->|                      |                         |
  |                                |<-- "<jwt_string>" ---------|                      |                         |
  |                                |                                                   |                         |
  |                                |-- validateJwtToken(jwt) -->|                      |                         |
  |                                |<-- true -------------------|                      |                         |
  |                                |                                                   |                         |
  |                                |-- getUserNameFromJwt() --->|                      |                         |
  |                                |<-- "user1" ----------------|                      |                         |
  |                                |                                                   |                         |
  |                                |-- loadUserByUsername("user1") ------------------->|                         |
  |                                |<-- UserDetailsImpl -------------------------------|                         |
  |                                |                                                                             |
  |                                |-- Set SecurityContextHolder.getContext().setAuthentication(...)             |
  |                                |                                                                             |
  |                                |-- filterChain.doFilter(request, response) --------------------------------->|
  |                                |                                                             Executes logic: |
  |                                |                                                             authUtil.loggedInEmail()
  |<-- 200 OK JSON Data -----------|------------------------------------------------------------- Returns CartDTO |
```

1. **Incoming Request**: Client browser automatically attaches the cookie: `springBootEcom=<jwt>`.
2. **Filter Interception**: `AuthTokenFilter.doFilterInternal()` intercepts the request before reaching Spring MVC.
3. **Cookie Extraction**: `jwtUtils.getJwtFromCookie(request)` pulls the cookie value.
4. **Token Verification**:
   - `jwtUtils.validateJwtToken(jwt)` parses the signed claims using the Base64-decoded secret key.
   - Verifies the cryptographic HMAC signature hasn't been tampered with and ensures the token hasn't expired.
5. **Extract Identity**: `jwtUtils.getUserNameFromJwtToken(jwt)` reads the subject (`sub`).
6. **Populate Security Context**:
   - Fetches fresh authorities from `userDetailsService.loadUserByUsername(username)`.
   - Creates `UsernamePasswordAuthenticationToken` and sets it in `SecurityContextHolder`.
7. **Execution**: The request continues down the filter chain to the controller and service layer. Downstream code calls `AuthUtil` to obtain the user without parsing tokens again.
8. **Failure Handling**: If the JWT is missing or invalid on a protected endpoint, `AuthEntryPointJwt.commence()` catches the authorization failure and returns a `401 Unauthorized` JSON response.

---

### Flow 4: Sign-Out & Cookie Clearance (`/api/auth/signout`)

```
Client                     AuthController                      JwtUtils
  |                              |                                |
  |--- POST /api/auth/signout -->|                                |
  |                              |-- getCleanJwtCookie() -------->|
  |                              |<-- ResponseCookie (value=null) |
  |                              |                                |
  |<-- 200 OK -------------------|                                |
       Set-Cookie: springBootEcom=; Path=/api; Max-Age=0          |
       Body: { "message": "You have been signed out" }            |
```

1. **Client Request**: Hits `/api/auth/signout`.
2. **Clean Cookie Generation**: `jwtUtils.getCleanJwtCookie()` creates a cookie with value `null` and path `/api`.
3. **Browser Deletion**: Upon receiving `Set-Cookie` with an empty value / expired lifetime, the browser discards the stored cookie. Subsequent requests have no JWT.

---

## 4. Deep Dive: Security Configuration & Filter Chain

### `WebSecurityConfig.java`
**File:** [WebSecurityConfig.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/WebSecurityConfig.java)

This class is the central control room for security rules, filter registrations, cryptographic providers, and database bootstrapping.

#### Key Annotations:
- `@Configuration`: Marks this class as a source of Spring bean definitions.
- `@EnableWebSecurity`: Activates Spring Security's web protection and integrates the `FilterChainProxy`.
- `@EnableMethodSecurity`: Enables method-level authorization annotations (such as `@PreAuthorize("hasRole('ADMIN')")`).

#### Line-by-Line Code Breakdown & Mechanics:

```java
@Bean
public AuthTokenFilter authenticationJwtTokenFilter() {
    return new AuthTokenFilter();
}
```
* **What it does**: Declares our custom JWT filter as a Spring Bean so it can be added to the HTTP security pipeline.

```java
@Bean
public DaoAuthenticationProvider authenticationProvider() {
    DaoAuthenticationProvider authenticationProvider = new DaoAuthenticationProvider(userDetailsService);
    authenticationProvider.setPasswordEncoder(passwordEncoder());
    return authenticationProvider;
}
```
* **What it does**: Configures the standard database-backed authentication provider.
* **Behind the scenes**: Binds `UserDetailsService` (for looking up users in PostgreSQL) with `BCryptPasswordEncoder` (for verifying password hashes).

```java
@Bean
public AuthenticationManager authenticationManager(AuthenticationConfiguration authConfig) {
    return authConfig.getAuthenticationManager();
}
```
* **What it does**: Exposes Spring's global `AuthenticationManager` as a bean so `AuthController` can inject and invoke it during sign-in.

```java
@Bean
public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
}
```
* **What it does**: Uses the BCrypt adaptive hashing algorithm with an internal salt.
* **Behind the scenes**: BCrypt hashes look like `$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy`. The salt is generated randomly and embedded directly in the hash string, protecting against rainbow table attacks.

```java
@Bean
SecurityFilterChain SecurityFilterChain(HttpSecurity http) throws Exception {
    http
        .csrf(csrf -> csrf.disable())
        .exceptionHandling(exception -> exception.authenticationEntryPoint(unauthorizedHandler))
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(auth ->
                auth.requestMatchers("/api/auth/**").permitAll()
                    .requestMatchers("/h2-console/**").permitAll()
                    .requestMatchers("/swagger-ui/**").permitAll()
                    .requestMatchers("/api/test/**").permitAll()
                    .requestMatchers("/images/**").permitAll()
                    .anyRequest().authenticated());

    http.headers(headers -> headers.frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin));
    http.authenticationProvider(authenticationProvider());
    http.addFilterBefore(authenticationJwtTokenFilter(), UsernamePasswordAuthenticationFilter.class);

    return http.build();
}
```
* **Behind the scenes breakdown**:
  1. `csrf.disable()`: Disables Cross-Site Request Forgery protection. Safe because our API is stateless and authentication relies on tokens verified per request.
  2. `exceptionHandling(...)`: Directs any unauthenticated access attempts to `AuthEntryPointJwt`, preventing standard HTML redirect screens.
  3. `SessionCreationPolicy.STATELESS`: Tells Spring **never** to create an `HttpSession`. No `JSESSIONID` cookies are produced.
  4. `authorizeHttpRequests(...)`: Whitelists `/api/auth/**` (login, signup), H2 console, and images. All other endpoints require valid authentication.
  5. `frameOptions(sameOrigin)`: Allows embedded iframes from the same origin, required for H2 console or embedded viewers.
  6. `addFilterBefore(authenticationJwtTokenFilter(), UsernamePasswordAuthenticationFilter.class)`: Ensures that incoming requests have their JWT validated **before** Spring checks if the request is authenticated.

```java
@Bean
public CommandLineRunner initData(RoleRepository roleRepository, UserRepository userRepository, PasswordEncoder passwordEncoder) { ... }
```
* **What it does**: Automatically executes upon application startup.
* **Behind the scenes**: Ensures database integrity by checking if `ROLE_USER`, `ROLE_SELLER`, and `ROLE_ADMIN` exist in the `roles` table. If absent, it inserts them. It also seeds initial test users (`user1`, `seller1`, `admin`) with BCrypt-hashed passwords.

---

## 5. Deep Dive: JWT Subsystem (`com.ecommerce.sbecom.security.jwt`)

### `JwtUtils.java`
**File:** [JwtUtils.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/jwt/JwtUtils.java)

Responsible for cryptographic token creation, signing, parsing, and cookie packaging.

#### Injected Properties:
- `spring.app.jwtSecret`: Base64-encoded secret key used for HMAC-SHA256 signature generation.
- `spring.app.jwtExpirationMs`: Token validity period in milliseconds (e.g. `300000000`).
- `spring.ecom.app.jwtCookieName`: Name of the cookie (set to `springBootEcom`).

#### Key Methods:

1. **`getJwtFromCookie(HttpServletRequest request)`**:
   ```java
   public String getJwtFromCookie(HttpServletRequest request) {
       Cookie cookie = WebUtils.getCookie(request, jwtCookie);
       if (cookie != null) {
           return cookie.getValue();
       }
       return null;
   }
   ```
   * **Behind the scenes**: Uses Spring's `WebUtils` to scan incoming HTTP `Cookie` headers for a cookie matching key `springBootEcom`. If found, extracts the raw JWT token string.

2. **`generateJwtCookie(UserDetailsImpl user)`**:
   ```java
   public ResponseCookie generateJwtCookie(UserDetailsImpl user) {
       String jwt = generateTokenFromUsername(user.getUsername());
       ResponseCookie responseCookie = ResponseCookie.from(jwtCookie, jwt)
               .path("/api")
               .maxAge(24 * 60 * 60)
               .httpOnly(false)
               .build();
       return responseCookie;
   }
   ```
   * **Behind the scenes**: Generates the signed token string from the username, wraps it into a Spring `ResponseCookie` with scope restricted to `/api` paths and a 24-hour lifetime.

3. **`generateTokenFromUsername(String username)`**:
   ```java
   public String generateTokenFromUsername(String username) {
       return Jwts.builder()
               .subject(username)
               .issuedAt(new Date())
               .expiration(new Date((new Date()).getTime() + jwtExpirationMs))
               .signWith(key())
               .compact();
   }
   ```
   * **Behind the scenes**: Uses JJWT's fluent API to build a JWT structure:
     - **Header**: Automatically specified as `{"alg": "HS256", "typ": "JWT"}`.
     - **Payload (Claims)**: Sets `sub` (subject) to the username, `iat` (issued at), and `exp` (expiration timestamp).
     - **Signature**: Computes HMAC-SHA256(`header + "." + payload`, `key()`).
     - `compact()`: Base64URL-encodes all three sections and joins them with periods: `xxxxx.yyyyy.zzzzz`.

4. **`key()`**:
   ```java
   private Key key() {
       return Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtSecret));
   }
   ```
   * **Behind the scenes**: Converts the Base64 secret string into a high-entropy `SecretKey` suitable for HMAC signing.

5. **`validateJwtToken(String authToken)`**:
   ```java
   Jwts.parser().verifyWith((SecretKey) key()).build().parseSignedClaims(authToken);
   ```
   * **Behind the scenes**: Decodes the token, re-computes the HMAC hash using our secret key, and verifies that:
     1. The signature matches byte-for-byte (tamper detection).
     2. Current system time is strictly less than the `exp` claim.
     3. Catches specific exceptions: `MalformedJwtException`, `ExpiredJwtException`, `UnsupportedJwtException`, and `IllegalArgumentException`.

---

### `AuthTokenFilter.java`
**File:** [AuthTokenFilter.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/jwt/AuthTokenFilter.java)

#### Key Annotation & Inheritance:
- Extends `OncePerRequestFilter`: Guarantees this filter executes **exactly once per request dispatch**, preventing duplicate filter runs during internal forwards or error dispatches.

#### Filter Execution (`doFilterInternal`):
```java
@Override
protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
    try {
        String jwt = parseJwt(request);
        if (jwt != null && jwtUtils.validateJwtToken(jwt)) {
            String username = jwtUtils.getUserNameFromJwtToken(jwt);

            UserDetailsImpl userDetails = (UserDetailsImpl) userDetailsService.loadUserByUsername(username);

            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());

            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

            SecurityContextHolder.getContext().setAuthentication(authentication);
        }
    } catch (Exception e) {
        logger.error("Cannot set user authentication: {}", e);
    }

    filterChain.doFilter(request, response);
}
```
* **Behind the scenes**:
  1. Inspects the request cookie via `parseJwt(request)`.
  2. If the token is valid, queries `UserDetailsServiceImpl` to load the current roles and account state.
  3. Constructs an authenticated `UsernamePasswordAuthenticationToken`. The password parameter is deliberately passed as `null` here because the user has already proven their identity via the valid JWT signature.
  4. Stores the authentication object in `SecurityContextHolder.getContext()`.
  5. Calls `filterChain.doFilter(request, response)` so the next filter can proceed.

---

### `AuthEntryPointJwt.java`
**File:** [AuthEntryPointJwt.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/jwt/AuthEntryPointJwt.java)

Implements `AuthenticationEntryPoint`. This is triggered whenever an unauthenticated user attempts to access a protected resource and throws an `AuthenticationException`.

```java
@Override
public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException authException)
        throws IOException, ServletException {
    logger.error("Unauthorized error: {}", authException.getMessage());

    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);

    final Map<String, Object> body = new HashMap<>();
    body.put("status", HttpServletResponse.SC_UNAUTHORIZED);
    body.put("error", "Unauthorized");
    body.put("message", authException.getMessage());
    body.put("path", request.getServletPath());

    final ObjectMapper mapper = new ObjectMapper();
    mapper.writeValue(response.getOutputStream(), body);
}
```
* **Behind the scenes**: Instead of returning an HTML error page, it sets HTTP status code `401 Unauthorized` and directly serializes a JSON error payload into the HTTP response stream:
  ```json
  {
    "status": 401,
    "error": "Unauthorized",
    "message": "Full authentication is required to access this resource",
    "path": "/api/cart/users/cart"
  }
  ```

---

## 6. Deep Dive: User Details & Service Layer (`com.ecommerce.sbecom.security.services`)

### `UserDetailsImpl.java`
**File:** [UserDetailsImpl.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/services/UserDetailsImpl.java)

Implements Spring Security's core `UserDetails` interface. It acts as an adapter bridging the domain entity `User` with Spring Security's internal authentication engine.

#### Key Elements:
1. **Attributes**:
   - `id`: The primary key (`userId`) from the database.
   - `username`, `email`: Identity fields.
   - `password`: Marked with `@JsonIgnore` to prevent accidental serialization into JSON API responses.
   - `authorities`: Collection of `GrantedAuthority` objects representing roles.

2. **Static Factory Method `build(User user)`**:
   ```java
   public static UserDetailsImpl build(User user) {
       List<GrantedAuthority> grantedAuthorities = user.getRoles().stream()
               .map(role -> new SimpleGrantedAuthority(role.getRoleName().name()))
               .collect(Collectors.toList());
       return new UserDetailsImpl(
               user.getUserId(),
               user.getUsername(),
               user.getEmail(),
               user.getPassword(),
               grantedAuthorities
       );
   }
   ```
   * **Behind the scenes**: Transforms domain enum roles (`AppRole.ROLE_USER`, `AppRole.ROLE_ADMIN`) into Spring's `SimpleGrantedAuthority`.

3. **Status Flags**:
   - `isAccountNonExpired()`, `isAccountNonLocked()`, `isCredentialsNonExpired()`, `isEnabled()` all return `true`, signaling that the account is active.

---

### `UserDetailsServiceImpl.java`
**File:** [UserDetailsServiceImpl.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/services/UserDetailsServiceImpl.java)

Implements `UserDetailsService`.

```java
@Service
public class UserDetailsServiceImpl implements UserDetailsService {
    @Autowired
    UserRepository userRepository;

    @Override
    @Transactional
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User doesn't Exist with username " + username));
        return UserDetailsImpl.build(user);
    }
}
```
* **Behind the scenes**:
  - `@Transactional` ensures the database session remains open while Hibernate initializes user roles.
  - Queries `userRepository.findByUsername(username)`. If found, calls `UserDetailsImpl.build(user)` to convert the entity.

---

## 7. Deep Dive: Data Models & DTOs

### Models: `User`, `Role`, `AppRole`
- **[User.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/model/User.java)**:
  - Table: `users`
  - Unique constraints on `username` and `email`.
  - `@ManyToMany(fetch = FetchType.EAGER)` with `Role` through join table `user_role` (`user_id`, `role_id`).
  - Related to `Product`, `Address`, and `Cart`.
- **[Role.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/model/Role.java)**:
  - Table: `roles`
  - Stores `roleName` as `@Enumerated(EnumType.STRING)` (length 20).
- **[AppRole.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/model/AppRole.java)**:
  - Enum values: `ROLE_USER`, `ROLE_ADMIN`, `ROLE_SELLER`.

### Requests & Responses:
- **[LoginRequest.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/request/LoginRequest.java)**: Holds `username` and `password`.
- **[SignupRequest.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/request/SignupRequest.java)**: Validates input with `@NotBlank`, `@Email`, and `@Size`. Accepts `roles` as a `Set<String>`.
- **[UserInfoResponse.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/response/UserInfoResponse.java)**: Returns user ID, username, assigned role names list, and optional JWT string.
- **[MessageResponse.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/response/MessageResponse.java)**: Simple string wrapper for status messages.

---

## 8. Deep Dive: Authentication Controller (`AuthController.java`)
**File:** [AuthController.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/controller/AuthController.java)

Exposes REST endpoints under base path `/api/auth`:

| Method | Endpoint | Description | Public / Protected |
|---|---|---|---|
| `POST` | `/api/auth/signup` | Registers new user account with encrypted password | Public |
| `POST` | `/api/auth/signin` | Authenticates credentials and sets JWT cookie | Public |
| `POST` | `/api/auth/signout` | Clears authentication cookie | Public |
| `GET` | `/api/auth/username` | Returns current username string | Protected |
| `GET` | `/api/auth/user` | Returns authenticated user profile details | Protected |

### Key Logic in `/signin`:
```java
Authentication authentication = authenticationManager
        .authenticate(new UsernamePasswordAuthenticationToken(loginRequest.getUsername(), loginRequest.getPassword()));

SecurityContextHolder.getContext().setAuthentication(authentication);

UserDetailsImpl userDetails = (UserDetailsImpl) authentication.getPrincipal();
ResponseCookie jwtCookie = jwtUtils.generateJwtCookie(userDetails);

List<String> roles = userDetails.getAuthorities().stream()
        .map(item -> item.getAuthority())
        .collect(Collectors.toList());

UserInfoResponse response = new UserInfoResponse(userDetails.getId(), userDetails.getUsername(), roles, jwtCookie.toString());

return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, jwtCookie.toString()).body(response);
```
1. Delegates validation to `authenticationManager`.
2. Stores authentication in the thread-bound `SecurityContextHolder`.
3. Issues the cookie and adds the `Set-Cookie` header to the HTTP response.

---

## 9. Deep Dive: Util Layer (`com.ecommerce.sbecom.util`)

### `AuthUtil.java` Complete Analysis
**File:** [AuthUtil.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/util/AuthUtil.java)

```java
package com.ecommerce.sbecom.util;

import com.ecommerce.sbecom.model.User;
import com.ecommerce.sbecom.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;

@Component
public class AuthUtil {

    @Autowired
    UserRepository userRepository;

    public String loggedInEmail() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        User user = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new UsernameNotFoundException("User Not Found with username: " + authentication.getName()));

        return user.getEmail();
    }

    public Long loggedInUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        User user = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new UsernameNotFoundException("User Not Found with username: " + authentication.getName()));

        return user.getUserId();
    }

    public User loggedInUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        User user = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new UsernameNotFoundException("User Not Found with username: " + authentication.getName()));
        return user;
    }
}
```

### Why `AuthUtil` Exists: The Architecture Problem It Solves
Without `AuthUtil`, every controller endpoint would either need:
1. To require client requests to send `userId` or `email` as request parameters or body fields (which is a **critical security vulnerability**, as malicious users could modify the parameter to manipulate other people's carts, orders, or addresses).
2. Or every single service method would need `Authentication` or `Principal` injected into the controller and passed down through 3–4 layers of method calls.

`AuthUtil` solves this cleanly:
- It encapsulates user identity retrieval directly from the cryptographically verified `SecurityContextHolder`.
- Clients never need to pass their own `userId` or `email`. The identity is guaranteed by the server-verified JWT.

### Method-by-Method Breakdown:
1. **`loggedInEmail()`**:
   - Queries `SecurityContextHolder.getContext().getAuthentication()`.
   - Reads `authentication.getName()` (the verified username).
   - Looks up the user in `UserRepository` and returns `user.getEmail()`.
2. **`loggedInUserId()`**:
   - Fetches the persistent database ID (`user.getUserId()`) for queries matching foreign keys.
3. **`loggedInUser()`**:
   - Returns the managed JPA `User` entity instance, allowing other entities (`Address`, `Cart`, `Product`, `Order`) to establish relationship links directly.

---

### Real-World Business Usage across Cart, Address, and Order Modules

Here is how `AuthUtil` powers the business services across the application:

#### 1. In `CartServiceImpl.java`:
```java
// Retrieving the active user's cart without passing userId
String emailId = authUtil.loggedInEmail();
Cart cart = cartRepository.findCartByEmail(emailId);

// Creating a brand-new cart for a user
Cart cart = new Cart();
cart.setTotalPrice(0.00);
cart.setUser(authUtil.loggedInUser());
Cart newCart = cartRepository.save(cart);
```

#### 2. In `AddressController.java`:
```java
@PostMapping("/addresses")
public ResponseEntity<AddressDTO> createAddress(@Valid @RequestBody AddressDTO addressDTO) {
    User user = authUtil.loggedInUser();
    AddressDTO savedAddressDTO = addressService.createAddress(addressDTO, user);
    return new ResponseEntity<>(savedAddressDTO, HttpStatus.CREATED);
}
```
* **Security guarantee**: The address is automatically bound to whichever user is authenticated in the current session. A user cannot add addresses to another user's account.

#### 3. In `OrderController.java`:
```java
@PostMapping("/order/users/payments/{paymentMethod}")
public ResponseEntity<OrderDTO> orderProducts(@PathVariable String paymentMethod, @RequestBody OrderRequestDTO orderRequestDTO) {
    String emailId = authUtil.loggedInEmail();
    OrderDTO order = orderService.placeOrder(
            emailId,
            orderRequestDTO.getAddressId(),
            paymentMethod,
            orderRequestDTO.getPgName(), ...);
    return new ResponseEntity<>(order, HttpStatus.CREATED);
}
```
* **Security guarantee**: An order is placed strictly for the email bound to the JWT token.

---

### Behind the Scenes: ThreadLocal, SecurityContext, and Persistence Sync

1. **ThreadLocal Binding**:
   When `AuthTokenFilter` executes on the incoming HTTP request thread, it sets the authentication token into `SecurityContextHolder`.
2. **Context Propagation**:
   When execution enters `CartServiceImpl` or `AddressController` on that same thread, calling `authUtil.loggedInUser()` queries the exact same `SecurityContext` without any synchronization overhead.
3. **JPA Entity Association**:
   `authUtil.loggedInUser()` fetches the `User` entity within the current transactional persistence context. When setting `cart.setUser(user)`, Hibernate can properly attach foreign key constraints in the database.
4. **Clean Tear-Down**:
   When the HTTP response is sent back to the client, Spring Security clears the `SecurityContext` from the thread, ensuring no data leaks to subsequent requests handled by the recycled Tomcat thread.

---

## 10. Summary Matrix: Class Responsibilities at a Glance

| Package | Class | Role / Responsibility | Key Collaborators |
|---|---|---|---|
| `security` | [WebSecurityConfig.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/WebSecurityConfig.java) | Central security rules, filter order, encryption beans, and role initialization. | `AuthTokenFilter`, `DaoAuthenticationProvider`, `AuthEntryPointJwt` |
| `security.jwt` | [JwtUtils.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/jwt/JwtUtils.java) | Low-level token building, signing, parsing, validation, and cookie formatting. | JJWT library, `ResponseCookie` |
| `security.jwt` | [AuthTokenFilter.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/jwt/AuthTokenFilter.java) | Intercepts HTTP requests, reads cookies, verifies tokens, and sets `SecurityContext`. | `JwtUtils`, `UserDetailsServiceImpl`, `SecurityContextHolder` |
| `security.jwt` | [AuthEntryPointJwt.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/jwt/AuthEntryPointJwt.java) | Returns structured 401 Unauthorized JSON when unauthenticated requests hit protected routes. | `HttpServletResponse`, Jackson `ObjectMapper` |
| `security.services` | [UserDetailsImpl.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/services/UserDetailsImpl.java) | Adapter converting domain `User` entity to Spring Security's `UserDetails`. | `SimpleGrantedAuthority`, `User` |
| `security.services` | [UserDetailsServiceImpl.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/security/services/UserDetailsServiceImpl.java) | Loads user credentials and roles from the database by username. | `UserRepository`, `UserDetailsImpl` |
| `controller` | [AuthController.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/controller/AuthController.java) | REST endpoints for signup, signin, signout, and fetching authenticated user details. | `AuthenticationManager`, `JwtUtils`, `UserRepository`, `RoleRepository` |
| `util` | [AuthUtil.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/util/AuthUtil.java) | Helper providing verified user entity, email, and ID to business services via `SecurityContextHolder`. | `SecurityContextHolder`, `UserRepository`, Services & Controllers |
| `model` | [User.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/model/User.java) | Entity modeling accounts, hashed passwords, roles, products, carts, and addresses. | `Role`, `Cart`, `Product`, `Address` |
| `model` | [Role.java](file:///c:/Users/Lenovo/OneDrive/Desktop/SPRING-01/sb-ecom/src/main/java/com/ecommerce/sbecom/model/Role.java) | Entity modeling security roles mapped to the `AppRole` enum. | `AppRole`, `User` |
