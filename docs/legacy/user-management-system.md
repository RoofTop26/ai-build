# Tài liệu legacy: user-management-system (backend)

> Phạm vi: chỉ đọc code thật (`pom.xml`, `src/`, `application.properties`, `.env.example`, `.mvn/`, `.git` metadata). Đã **bỏ qua** `.specify/`, `.claude/`, `specs/`, và cũng không dùng `ARCHITECTURE.md`/`ENDPOINTS.md`/`docs/*.svg` làm nguồn.
> Không sửa file code nào. Không ghi giá trị secret.
>
> **Quy ước đường dẫn**: thư mục gốc project thật là `user-management-system/user-management-system/` (lồng 2 cấp; cấp ngoài chỉ chứa `.vscode`, `.postman`, `postman/` rỗng). Trong tài liệu này:
> - `ROOT` = `user-management-system/user-management-system/`
> - `J` = `ROOT/src/main/java/com/example/user_management_system/`
>
> Nhãn `[CHƯA CHẮC]` = suy luận từ code chưa chạy thử / không có bằng chứng trực tiếp.

---

## 1. Tech stack

| Hạng mục | Giá trị | Bằng chứng |
|---|---|---|
| Ngôn ngữ | Java **26** (`java.version`) | `ROOT/pom.xml` |
| Framework | Spring Boot **4.1.0** (`spring-boot-starter-parent`) | `ROOT/pom.xml` |
| Web | `spring-boot-starter-webmvc` (Spring MVC, REST) | `ROOT/pom.xml` |
| ORM | `spring-boot-starter-data-jpa` (Hibernate; version do parent quản lý) [CHƯA CHẮC số version cụ thể] | `ROOT/pom.xml` |
| Validation | `spring-boot-starter-validation` (Jakarta Validation) | `ROOT/pom.xml` |
| Database | **MySQL** qua `mysql-connector-j` (runtime, version do parent quản lý). URL bắt buộc SSL: `useSSL=true&requireSSL=true`, `serverTimezone=Asia/Ho_Chi_Minh` | `ROOT/pom.xml`, `ROOT/src/main/resources/application.properties` |
| Cache / rate-limit store | **Redis** qua `spring-boot-starter-data-redis` (dùng `StringRedisTemplate`) | `ROOT/pom.xml`, `J service/RateLimitService.java` |
| JWT | `io.jsonwebtoken` jjwt-api/impl/jackson **0.13.0** | `ROOT/pom.xml` |
| Băm mật khẩu | `spring-security-crypto` → `BCryptPasswordEncoder` (**KHÔNG** có `spring-boot-starter-security`) | `ROOT/pom.xml`, `J config/PasswordConfig.java` |
| Email | Mailgun REST API gọi bằng `java.net.http.HttpClient` (không dùng SDK / spring-mail) | `J service/EmailService.java` |
| Build | Maven Wrapper, Maven **3.9.16** (wrapper 3.3.4, `only-script`) | `ROOT/.mvn/wrapper/maven-wrapper.properties` |
| Test libs | `spring-boot-starter-data-jpa-test`, `spring-boot-starter-webmvc-test` | `ROOT/pom.xml` |
| Docker | **Không có** (không có Dockerfile/docker-compose trong `git ls-files`) | `git ls-files` |
| CI/CD | **Không có** (không có `.github/`, không có pipeline file) | `git ls-files` |
| Lưu file | Ổ đĩa local `uploads/products/` | `J service/FileStorageService.java` |
| Không dùng | Lombok, OpenAPI/Swagger, Actuator, Flyway/Liquibase, Spring Security starter | `ROOT/pom.xml` |

Artifact: `com.example:user-management-system:0.0.1-SNAPSHOT`. `ROOT/target/` có sẵn jar build (`user-management-system-0.0.1-SNAPSHOT.jar`), bị `.gitignore` bỏ qua.

## 2. Kiến trúc & cấu trúc package

Monolith REST API, kiến trúc phân lớp Controller → Service → Repository (Spring Data JPA). Một ứng dụng phục vụ **2 khu vực**: `/admin/**` (back-office) và `/portal/**` (khách hàng). Frontend là project riêng (không có trong repo này); CORS cho phép `http://localhost:5173` và `http://localhost:5174` (`J config/WebConfig.java`) — [CHƯA CHẮC] cổng nào ứng với admin-portal / user-portal.

```
J
├── UserManagementSystemApplication.java   (@SpringBootApplication, @EnableAsync)
├── config/        PasswordConfig (BCrypt bean), WebConfig (CORS + serve /uploads/**)
├── filter/        JwtAuthenticationFilter (xác thực + phân quyền theo prefix URL)
├── util/          JwtUtil (tạo/parse JWT)
├── controller/    13 controller (xem mục 5)
├── service/       AdminService, UserService, UserAuthService, ProductService, CategoryService,
│                  CartService, OrderService, EmailService, FileStorageService, RateLimitService
├── repository/    7 Spring Data JPA repository
├── specification/ ProductSpecification (tìm kiếm động)
├── entity/        Admin, User, Category, Product, CartItem, Order, OrderItem
├── dto/request/   11 request DTO ;  dto/response/ 12 response DTO
└── exception/     14 exception tự định nghĩa + GlobalExceptionHandler
```
Resource: `ROOT/src/main/resources/application.properties` (không có `static/`, `templates/`, không có profile-specific file).

## 3. Tính năng theo module

**Admin management** (`AdminController`, `AdminService`): tạo/sửa(PUT)/vá(PATCH)/xóa/liệt kê/xem admin; đăng nhập admin. Cấm admin tự xóa chính mình.

**User management (back-office)** (`UserController`, `UserService`): liệt kê (phân trang), xem, tạo, sửa, vá, xóa user.

**Portal auth & profile** (`UserAuthController`, `UserAuthService`): đăng ký → email xác nhận → kích hoạt; đăng nhập; quên/đặt lại mật khẩu qua email; xem/sửa hồ sơ; đổi mật khẩu.

**Category** (`CategoryController` admin CRUD; `PublicCategoryController` đọc công khai chỉ ACTIVE).

**Product** (`ProductController` admin CRUD + search + upload ảnh; `PublicProductController` đọc/tìm kiếm công khai chỉ ACTIVE). Tìm theo keyword (name/description LIKE), khoảng giá, category (`ProductSpecification`).

**Cart** (`CartController`, `CartService`): xem giỏ, thêm (cộng dồn nếu đã có), đổi số lượng, xóa 1 item, xóa toàn bộ.

**Order** (`OrderController` cho user; `AdminOrderController` cho admin; `OrderService`): checkout từ giỏ → tạo order PENDING, trừ kho; user hủy đơn PENDING; admin xác nhận / hủy (hoàn kho).

**Statistics** (`StatisticsController` → `OrderService.getStatistics`): doanh thu (tổng đơn CONFIRMED), số đơn theo trạng thái, tổng user/product/category, top 5 sản phẩm bán chạy.

**Upload ảnh sản phẩm** (`ProductController.uploadImage`, `FileStorageService`).

## 4. Màn hình / route frontend

Không có frontend trong project này (không có `static/`, `templates/`, `package.json`). Các màn hình nằm ở project khác (admin-portal, user-portal) — xem tài liệu tương ứng.

## 5. API endpoints

Vai trò lấy từ `J filter/JwtAuthenticationFilter.java`: **Public** = nằm trong `shouldNotFilter`; **ADMIN** = path bắt đầu `/admin/`; **USER** = path bắt đầu `/portal/`. Lỗi trả dạng `{"error": "..."}`.

### 5.1 Admin (`J controller/AdminController.java`)
| Method | Path | Chức năng | Role |
|---|---|---|---|
| POST | `/admin/admins` | Tạo admin | **Public** ⚠️ (bị bypass trong filter — xem mục 11) |
| POST | `/admin/login` | Đăng nhập admin → JWT | Public |
| GET | `/admin/admins` | Danh sách admin | ADMIN |
| GET | `/admin/admins/{id}` | Chi tiết admin | ADMIN |
| PUT | `/admin/admins/{id}` | Thay toàn bộ username+password | ADMIN |
| PATCH | `/admin/admins/{id}` | Sửa từng phần | ADMIN |
| DELETE | `/admin/admins/{id}` | Xóa admin (không được tự xóa) | ADMIN |

### 5.2 User (back-office) (`J controller/UserController.java`)
| Method | Path | Chức năng | Role |
|---|---|---|---|
| GET | `/admin/users?page&size` | Danh sách user (mặc định page=0,size=10) | ADMIN |
| GET | `/admin/users/{id}` | Chi tiết (trả nguyên entity `User`) | ADMIN |
| POST | `/admin/users` | Tạo user | ADMIN |
| PUT | `/admin/users/{id}` | Sửa name/dob/status | ADMIN |
| PATCH | `/admin/users/{id}` | Vá name/dob/status | ADMIN |
| DELETE | `/admin/users/{id}` | Xóa user | ADMIN |

### 5.3 Category (`J controller/CategoryController.java`, `PublicCategoryController.java`)
| Method | Path | Chức năng | Role |
|---|---|---|---|
| GET | `/admin/categories`, `/admin/categories/{id}` | Xem (mọi status) | ADMIN |
| POST | `/admin/categories` | Tạo | ADMIN |
| PUT / PATCH | `/admin/categories/{id}` | Sửa / vá | ADMIN |
| DELETE | `/admin/categories/{id}` | Xóa (chặn nếu còn sản phẩm) | ADMIN |
| GET | `/portal/categories`, `/portal/categories/{id}` | Chỉ category ACTIVE | Public |

### 5.4 Product (`J controller/ProductController.java`, `PublicProductController.java`)
| Method | Path | Chức năng | Role |
|---|---|---|---|
| GET | `/admin/products?page&size` | Danh sách mọi status | ADMIN |
| GET | `/admin/products/search?keyword&minPrice&maxPrice&categoryId&page&size` | Tìm kiếm (mọi status) | ADMIN |
| GET | `/admin/products/{id}`, `/admin/products/category/{categoryId}` | Xem | ADMIN |
| POST | `/admin/products/upload-image` (multipart `file`) | Upload ảnh → `{"url":"/uploads/products/<uuid>.<ext>"}` | ADMIN |
| POST | `/admin/products` | Tạo | ADMIN |
| PUT / PATCH | `/admin/products/{id}` | Sửa / vá | ADMIN |
| DELETE | `/admin/products/{id}` | Xóa | ADMIN |
| GET | `/portal/products?page&size` | Sản phẩm ACTIVE | Public |
| GET | `/portal/products/search?...` | Tìm kiếm ACTIVE | Public |
| GET | `/portal/products/{id}`, `/portal/products/category/{categoryId}` | Xem ACTIVE | Public |
| GET | `/uploads/**` | Tải file ảnh tĩnh (`J config/WebConfig.java`) | Public |

### 5.5 Portal auth/profile (`J controller/UserAuthController.java`)
| Method | Path | Chức năng | Role |
|---|---|---|---|
| POST | `/portal/register` | Đăng ký (status=INACTIVE, gửi mail xác nhận) | Public |
| POST | `/portal/verify-email` body `{token}` | Kích hoạt tài khoản | Public |
| POST | `/portal/login` | Đăng nhập → JWT role USER | Public |
| POST | `/portal/forgot-password` | Gửi mail đặt lại MK (luôn trả message trung tính) | Public |
| POST | `/portal/reset-password` | Đặt lại MK bằng token | Public |
| GET | `/portal/me` | Xem hồ sơ | USER |
| PATCH | `/portal/me` | Sửa name/dob | USER |
| PATCH | `/portal/me/password` | Đổi mật khẩu | USER |

### 5.6 Cart (`J controller/CartController.java`)
| Method | Path | Chức năng | Role |
|---|---|---|---|
| GET | `/portal/cart` | Xem giỏ + tổng tiền | USER |
| POST | `/portal/cart` | Thêm `{productId, quantity}` | USER |
| PUT | `/portal/cart/{itemId}` | Đổi số lượng | USER |
| DELETE | `/portal/cart/{itemId}` | Xóa 1 item | USER |
| DELETE | `/portal/cart` | Xóa hết | USER |

### 5.7 Order (`J controller/OrderController.java`, `AdminOrderController.java`, `StatisticsController.java`)
| Method | Path | Chức năng | Role |
|---|---|---|---|
| POST | `/portal/checkout` body `{note}` | Tạo đơn từ giỏ | USER |
| GET | `/portal/orders?page&size` | Đơn của tôi (mới nhất trước) | USER |
| GET | `/portal/orders/{id}` | Chi tiết đơn của tôi | USER |
| POST | `/portal/orders/{id}/cancel` | Hủy đơn PENDING | USER |
| GET | `/admin/orders?page&size`, `/admin/orders/{id}` | Xem mọi đơn | ADMIN |
| PATCH | `/admin/orders/{id}/confirm` | PENDING → CONFIRMED | ADMIN |
| PATCH | `/admin/orders/{id}/cancel` | Hủy (từ PENDING hoặc CONFIRMED), hoàn kho | ADMIN |
| GET | `/admin/statistics` | Thống kê | ADMIN |

## 6. Database

Hibernate `ddl-auto=update` (schema sinh từ entity, không có migration). Mọi PK `IDENTITY` (`J entity/*.java`).

| Bảng (entity) | Cột chính | Ghi chú |
|---|---|---|
| `admins` (Admin) | id, username, password | `username` **không** có unique constraint ở DB (chỉ kiểm tra trong service) |
| `users` (User) | id, username (unique), password, name, email (unique), dob, status (ACTIVE/INACTIVE), createdAt, updatedAt | |
| `categories` (Category) | id, name (unique), description, status (ACTIVE/INACTIVE), createdAt, updatedAt | |
| `products` (Product) | id, name, description, price (BigDecimal), stock, imageUrl, status (ACTIVE/INACTIVE), category_id, createdAt, updatedAt, **version** (`@Version`, optimistic lock) | |
| `cart_items` (CartItem) | id, user_id, product_id, quantity, createdAt, updatedAt | Không có unique (user, product) ở DB |
| `orders` (Order) | id, user_id, totalAmount, status (PENDING/CONFIRMED/CANCELLED), note, createdAt, updatedAt | |
| `order_items` (OrderItem) | id, order_id, product_id, productName, price, quantity, subtotal | Snapshot tên/giá tại thời điểm mua |

Quan hệ (đều `@ManyToOne`, một chiều, không có `@OneToMany`): Product→Category; CartItem→User, CartItem→Product; Order→User; OrderItem→Order, OrderItem→Product.
Truy vấn đặc biệt: top sản phẩm (JPQL group by) `J repository/OrderItemRepository.java`; tổng doanh thu `J repository/OrderRepository.java`; tìm kiếm động `J specification/ProductSpecification.java`.

## 7. Auth & phân quyền

- **Không dùng Spring Security** (chỉ `spring-security-crypto`). Không có `SecurityFilterChain`/`@PreAuthorize`. Toàn bộ xác thực + phân quyền nằm trong **một servlet filter tự viết** `J filter/JwtAuthenticationFilter.java` (`@Component`, `OncePerRequestFilter`, áp dụng cho mọi request).
- **Luồng**: bỏ qua `OPTIONS` và whitelist trong `shouldNotFilter` → còn lại bắt buộc header `Authorization: Bearer <jwt>` (thiếu → 401; token sai/hết hạn → 401) → lấy `username`, `role` đặt vào request attribute `authenticatedUser`/`authenticatedRole` → controller đọc `authenticatedUser` để biết ai gọi.
- **Role**: chỉ 2 role, nằm trong claim `role` của JWT: `ADMIN` (từ bảng `admins`) và `USER` (từ bảng `users`). Phân quyền theo prefix URL: `/admin/**` cần ADMIN (403 nếu khác), `/portal/**` cần USER (403 nếu khác). Không có permission chi tiết hơn role.
- **Whitelist (không cần token)**: `POST /admin/admins`, `POST /admin/login`, `POST /portal/{register,verify-email,login,forgot-password,reset-password}`, `GET /portal/categories[/**]`, `GET /portal/products[/**]`, `GET /uploads/**`.
- **JWT** (`J util/JwtUtil.java`): HMAC (`Keys.hmacShaKeyFor(secret.getBytes())`, thuật toán suy từ độ dài key [CHƯA CHẮC]); claims: `sub`=username, `role`, `iat`, `exp`. Hạn: access token **24h**; reset token **15 phút** (claim `purpose=reset`); verify-email token **24h** (claim `purpose=verify`). Không có refresh token, không có logout/thu hồi token.
- **Đăng nhập**: `AdminService.login`, `UserAuthService.login` → so BCrypt → trả `LoginResponse(token, username, role)`. User `INACTIVE` bị từ chối (403, "Tài khoản chưa được kích hoạt...").
- **Rate limit đăng nhập**: 5 lần/60 giây theo key `login:<username>` (fixed window, Redis `INCR`); vượt ngưỡng ném `InvalidLoginException` (401, cùng message "Sai username hoặc password"). Redis lỗi → **bỏ qua rate limit** (fail-open) (`J service/AdminService.java`, `J service/UserAuthService.java`, `J service/RateLimitService.java`).
- **Mật khẩu**: BCrypt mặc định (strength mặc định) (`J config/PasswordConfig.java`).
- **CORS**: `/**`, origins cố định `http://localhost:5173`, `http://localhost:5174`, mọi method/header (`J config/WebConfig.java`).

## 8. Tích hợp ngoài

| Dịch vụ | Cách dùng | Bằng chứng |
|---|---|---|
| **Mailgun** | POST `https://api.mailgun.net/v3/{domain}/messages` (Basic auth `api:<key>`), gửi 2 loại mail: xác nhận đăng ký (`<PORTAL_URL>/verify-email?token=…`) và đặt lại mật khẩu (`<PORTAL_URL>/reset-password?token=…`). Gửi `@Async` (cần `@EnableAsync` — có). Sender `no-reply@<domain>`. | `J service/EmailService.java`, `J service/UserAuthService.java` |
| **Redis** | Chỉ để rate limit (login, register theo email, forgot-password theo email) | `J service/RateLimitService.java` |
| **MySQL** | Nguồn dữ liệu chính (SSL bắt buộc) | `application.properties` |
| **Local filesystem** | Ảnh sản phẩm lưu `uploads/products/<uuid>.<ext>` (đường dẫn tương đối theo thư mục chạy), phục vụ qua `/uploads/**` | `J service/FileStorageService.java`, `J config/WebConfig.java` |

Không có: cloud storage (S3…), payment, SMS, OAuth/SSO.

## 9. Business rules & validation quan trọng

**Đăng ký / tài khoản** (`J service/UserAuthService.java`)
- Username phải duy nhất (409 nếu trùng). Email trùng không được kiểm tra trong service → dựa vào unique constraint DB → `DataIntegrityViolationException` → 409 "Dữ liệu bị trùng".
- Rate limit đăng ký: 1 lần / 300s / email (key `register:<email>`).
- User mới có `status=INACTIVE`; chỉ `ACTIVE` sau khi gọi verify-email với token `purpose=verify`.
- Forgot-password: rate limit 1 lần/60s/email; luôn trả cùng message dù email có tồn tại hay không (chống dò email); quá rate limit thì im lặng bỏ qua.
- Reset-password: token phải hợp lệ và `purpose=reset`.
- Đổi mật khẩu: phải đúng mật khẩu cũ (sai → `InvalidLoginException`, 401).
- Validation `RegisterRequest`: username/name/email NotBlank, email đúng định dạng, password ≥ 6 ký tự, dob `@Past` và bắt buộc. Mật khẩu mới (reset/change) ≥ 6 ký tự.
- `PATCH /portal/me` chỉ cập nhật `name` (không blank) và `dob`; bỏ qua email/username/password.

**Admin** (`J service/AdminService.java`): username duy nhất (check trong service); không được tự xóa; `AdminRequest` **không có** annotation validation.

**User (back-office)** (`J service/UserService.java`): PUT/PATCH chỉ đổi name/dob/status; tạo user mặc định `ACTIVE`, password tùy chọn, **không set email**; `UserRequest` bắt buộc `name` + `dob` (`@Past`). Kiểm tra "không tự xóa" so username user với username admin gọi.

**Category** (`J service/CategoryService.java`): tên duy nhất; mặc định status ACTIVE; **không xóa được** nếu còn product (409 `CategoryHasProductsException`); public chỉ thấy ACTIVE.

**Product** (`J dto/request/ProductRequest.java`, `J service/ProductService.java`): name NotBlank, price ≥ 0 (NotNull), stock ≥ 0 (NotNull), categoryId NotNull (phải tồn tại). Public chỉ thấy ACTIVE. `Product.version` = optimistic locking.

**Upload ảnh** (`J service/FileStorageService.java`): không rỗng; ≤ 5MB (cũng `spring.servlet.multipart.max-file-size/max-request-size=5MB`); đuôi file ∈ {jpg, png, webp} **và** content-type ∈ {image/jpeg, image/png, image/webp}; tên lưu = UUID.

**Giỏ hàng** (`J service/CartService.java`): `quantity ≥ 1`; sản phẩm phải ACTIVE; tổng số lượng (cộng dồn với item cũ) ≤ stock; item chỉ thao tác được bởi chủ giỏ (người khác → 404 `CartItemNotFoundException`). Giỏ **không giữ chỗ** tồn kho.

**Checkout & đơn hàng** (`J service/OrderService.java`)
- `@Transactional`. Giỏ rỗng → 400. Mỗi sản phẩm phải ACTIVE và đủ stock. Trừ stock, tạo `Order(PENDING)`, tạo `OrderItem` (snapshot tên/giá/subtotal), xóa giỏ.
- User hủy: chỉ khi `PENDING`; hoàn stock.
- Admin confirm: chỉ từ `PENDING`. Admin cancel: từ `PENDING` hoặc `CONFIRMED` (không từ `CANCELLED`); hoàn stock.
- Đơn không thuộc về user → báo "Không tìm thấy đơn hàng" (không lộ sự tồn tại).
- Thống kê: doanh thu = tổng `totalAmount` của đơn `CONFIRMED`.
- Không có thanh toán, không có trạng thái giao hàng/hoàn tất (chỉ 3 trạng thái).

**Phân trang**: `page` mặc định 0, `size` mặc định 10, **không giới hạn size tối đa**.

**Mã lỗi** (`J exception/GlobalExceptionHandler.java`): NotFound→404; validation/order/cart/file/token→400; sai login→401; AccessDenied→403; trùng/ràng buộc→409; TooManyRequests→429; còn lại→500 (message gốc của exception được trả ra client).

## 10. Biến môi trường / config

Nạp từ biến môi trường OS hoặc file `.env` ở thư mục chạy (`spring.config.import=optional:file:./.env[.properties]`, OS ưu tiên hơn). `.env` **không** được git track (chỉ `.env.example` được track). Tên biến (xác nhận ở `.env.example`, `.env` và `application.properties`):

| Biến | Dùng cho |
|---|---|
| `DB_HOST`, `DB_PORT`, `DB_NAME` | URL MySQL |
| `DB_USERNAME`, `DB_PASSWORD` | Tài khoản MySQL (secret) |
| `JWT_SECRET` | Khóa ký JWT (secret; phải đủ dài cho HMAC) |
| `MAILGUN_API_KEY` | Mailgun (secret) |
| `MAILGUN_DOMAIN` | Domain gửi mail Mailgun |
| `PORTAL_URL` | Base URL của user-portal để dựng link verify/reset |
| `REDIS_HOST`, `REDIS_PORT` | Redis (không có biến password Redis) |

Config cố định trong code/properties (không qua env): `spring.jpa.hibernate.ddl-auto=update`, `spring.jpa.show-sql=true`, multipart 5MB, CORS origins, thời hạn JWT, thư mục upload `uploads/products`, giới hạn rate limit (5/60s login; 300s register; 60s forgot-password). Không có Spring profile.

## 11. Nợ kỹ thuật, rủi ro, chỗ thiếu test

**Bảo mật (nghiêm trọng)**
1. `POST /admin/admins` nằm trong whitelist của filter → **ai cũng tạo được tài khoản admin** không cần token (`J filter/JwtAuthenticationFilter.java`).
2. `GET /admin/users/{id}`, `POST/PUT/PATCH /admin/users` trả nguyên entity `User` → **lộ hash mật khẩu** trong JSON (không có `@JsonIgnore`/DTO) (`J controller/UserController.java`, `J entity/User.java`).
3. Reset/verify token là JWT stateless, **dùng lại được** trong thời hạn hiệu lực, không bị vô hiệu sau khi đổi mật khẩu. Không có logout/revoke; access token 24h.
4. Filter gọi `role.equals(...)` mà verify/reset token **không có claim `role`** → nếu dùng token đó như Bearer, `role == null` gây `NullPointerException` trong filter (không qua `GlobalExceptionHandler`, khả năng 500) [CHƯA CHẮC — suy luận, chưa chạy].
5. Rate-limit key `login:<username>` dùng chung cho admin và user; fail-open khi Redis lỗi; mọi lần thử (kể cả thành công) đều tính.
6. Upload chỉ kiểm tra đuôi + content-type do client gửi, không kiểm tra magic bytes. Ảnh upload được commit vào git (`uploads/products/*` nằm trong `git ls-files`).
7. CORS hard-code localhost; sẽ phải sửa khi deploy.
8. Admin: không có password policy; `createAdmin`/`PUT` với password null → `encoder.encode(null)` ném lỗi → 500 [CHƯA CHẮC].
9. Message lỗi 500 trả `ex.getMessage()` ra client (`handleGeneric`) → rò thông tin nội bộ.

**Đúng đắn / thiết kế**
- Race stock: `Product.@Version` có nhưng `OrderService` không bắt `ObjectOptimisticLockingFailureException` → xung đột đồng thời trả 500 chung chung [CHƯA CHẮC cách phản hồi thực tế].
- `admins.username` không unique ở DB (race tạo trùng); `cart_items` không unique (user, product).
- Xóa user/product đang được tham chiếu bởi cart/order → lỗi FK, bị `handleDataIntegrityViolation` báo sai thành "Dữ liệu bị trùng" (409) [CHƯA CHẮC, suy từ schema].
- `UserService.deleteUser` so username user với username admin — hai bảng khác nhau nên rule này gần như vô nghĩa.
- `CategoryService` tái dùng `UsernameAlreadyExistsException` cho tên category trùng → message sai ("Username đã tồn tại").
- "Không tìm thấy đơn hàng" dùng `OrderValidationException` → 400 thay vì 404.
- `ProductRequest.status` không `@NotNull` → có thể tạo sản phẩm status null (không hiển thị công khai).
- Category INACTIVE không ẩn các product thuộc nó.
- Keyword search `LIKE %...%` không escape wildcard, không index → chậm khi dữ liệu lớn.
- N+1 query (`getOrders`/`getAllOrders` gọi `findByOrderId` cho từng đơn; `@ManyToOne` mặc định EAGER).
- Admin gửi `size` rất lớn → không giới hạn.

**Vận hành / chất lượng code**
- `ddl-auto=update` + `show-sql=true` trong cấu hình duy nhất, không có migration, không có profile dev/prod.
- Dùng `System.out.println` trong `AdminService`, `EmailService` (in cả response Mailgun); logger của `EmailService` khai báo nhầm class `UserAuthService`; còn log debug "Bắt đầu gọi Mailgun…".
- Gửi mail `@Async` bằng executor mặc định, lỗi gửi bị nuốt (ném `RuntimeException` trong thread async, user không biết); không retry.
- `HttpClient` Mailgun hard-code endpoint US (`api.mailgun.net`), không timeout.
- Lặp code lớn trong `GlobalExceptionHandler` (cùng một pattern ~20 lần); `OrderRepository` có method List không dùng.
- Thư mục upload là đường dẫn tương đối theo CWD → mất dữ liệu khi chạy từ thư mục khác/container.
- Không Docker, không CI/CD, không health check/Actuator, không API docs (OpenAPI).
- Java 26 & Spring Boot 4.1.0 rất mới [CHƯA CHẮC mức hỗ trợ LTS]; jjwt 0.13.0 được pin thủ công.
- Version control: nhiều branch theo tuần/ngày (`feature/weekN-dayM…`) — dấu hiệu dự án học tập/tiến hóa dần (`git branch`), không có tag release.

**Test**: chỉ có 1 test `UserManagementSystemApplicationTests.contextLoads()` (`ROOT/src/test/java/com/example/user_management_system/UserManagementSystemApplicationTests.java`), cần đủ DB/Redis/biến môi trường mới chạy được. **Không có** unit/integration test cho service, filter, JWT, checkout/stock, upload, rate limit. Thư mục `postman/` (collections, environments) rỗng.
