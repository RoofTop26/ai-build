# Tài liệu legacy: user-portal (frontend khách hàng)

> Phạm vi: chỉ đọc code thật (`package.json`, `vite.config.js`, `src/**`, `index.html`, `.gitignore`, metadata git) và đối chiếu tên field với DTO của backend. Bỏ qua `.specify/`, `.claude/`, `specs/`. Không sửa code. Không có secret.
> `ROOT` = `user-portal/`. `[CHƯA CHẮC]` = suy luận, chưa chạy thử.
> Backend: xem `docs/legacy/user-management-system.md` (các endpoint `/portal/**`). Project anh em: `docs/legacy/admin-portal.md` (cùng stack, cùng mẫu code).

---

## 1. Tech stack

| Hạng mục | Giá trị | Bằng chứng |
|---|---|---|
| Ngôn ngữ | JavaScript (ES modules), SFC `<script setup>`; không TypeScript | `ROOT/package.json`, `ROOT/src/**` |
| Framework | **Vue 3** `^3.5.42` (cài 3.5.43) | `ROOT/package.json`, `node_modules/vue/package.json` |
| Router | **vue-router** `^5.3.1` (cài 5.3.1), history mode | `ROOT/package.json`, `ROOT/src/router/index.js` |
| HTTP | **axios** `^1.7.9` (cài 1.20.0) — range khác admin-portal (`^1.20.0`) | `ROOT/package.json` |
| Build | **Vite** `^8.2.2` (cài 8.3.0), `@vitejs/plugin-vue ^6.0.8`, `vite-plugin-vue-devtools ^8.2.1` | `ROOT/package.json`, `ROOT/vite.config.js` |
| Node | `^22.18.0 \|\| >=24.12.0` | `ROOT/package.json` |
| Dev server | cổng **5174** (`server.port`) | `ROOT/vite.config.js` |
| UI lib/CSS | Không có; style inline | `ROOT/src/**/*.vue` |
| State | Không Pinia/Vuex; `localStorage` + `provide/inject` | `ROOT/src/layouts/PortalLayout.vue` |
| Lint/format/test | Không có | `ROOT/package.json` |
| DB / cache | Không (frontend thuần) | — |
| Docker / CI-CD | Không có | `git ls-files` |

Scripts: `dev`, `build`, `preview`. Alias `@`→`src` khai báo nhưng code dùng import tương đối.

## 2. Kiến trúc & cấu trúc thư mục

SPA Vue 3; một axios instance dùng chung; mỗi view gọi API trực tiếp (không service/store).

```
ROOT
├── index.html, vite.config.js, jsconfig.json, package.json
├── public/favicon.ico
├── .postman/, postman/            (metadata workspace Postman, không phải code ứng dụng)
└── src/
    ├── main.js, App.vue           (<router-view/>)
    ├── api.js                     (axios + interceptors)
    ├── router/index.js            (routes + guard)
    ├── layouts/PortalLayout.vue   (navbar + giỏ hàng badge + <router-view/>)
    ├── components/Pagination.vue
    ├── utils/format.js            (formatPrice VND)
    └── views/                     (15 view)
```
5 view auth (Login/Register/Forgot/Reset/VerifyEmail) import tĩnh; các view còn lại lazy-load.

## 3. Tính năng theo module

- **Tài khoản**: đăng ký (gửi mail xác nhận), xác nhận email qua link, đăng nhập, quên mật khẩu, đặt lại mật khẩu qua link, xem hồ sơ, sửa hồ sơ (họ tên, ngày sinh), đổi mật khẩu, đăng xuất.
- **Duyệt sản phẩm** (công khai): danh sách + tìm kiếm (keyword, giá từ/đến, danh mục), phân trang 10/trang, chi tiết sản phẩm (ảnh, tồn kho).
- **Danh mục** (công khai): trang liệt kê danh mục (`CategoryBrowse.vue`); `ProductCatalog` nhận `?category=` để lọc [CHƯA CHẮC link nào dẫn tới query này — chỉ thấy `route.query.category` được đọc].
- **Giỏ hàng**: thêm từ trang chi tiết, đổi số lượng, xóa 1 dòng, xóa toàn bộ, tổng tiền; badge số dòng trên navbar.
- **Đặt hàng**: checkout từ giỏ kèm ghi chú → chuyển sang chi tiết đơn.
- **Đơn hàng**: lịch sử (phân trang), chi tiết, hủy đơn khi PENDING.

## 4. Màn hình / route frontend

`ROOT/src/router/index.js`

| Route | View | Cần đăng nhập | Ghi chú |
|---|---|---|---|
| `/login` | `PortalLogin.vue` | Không | Hiển thị `?message=` (vd sau reset MK) |
| `/register` | `PortalRegister.vue` | Không | |
| `/forgot-password` | `ForgotPassword.vue` | Không | |
| `/reset-password?token=` | `ResetPassword.vue` | Không | Token lấy từ query (link trong email) |
| `/verify-email?token=` | `VerifyEmail.vue` | Không | Tự gọi API khi mount |
| `/me` | `PortalProfile.vue` | **Có** | Trang đích sau login |
| `/me/edit` | `PortalEditProfile.vue` | Có | |
| `/me/password` | `PortalChangePassword.vue` | Có | |
| `/products` | `ProductCatalog.vue` | Không | |
| `/products/:id` | `ProductDetail.vue` | Không (xem); thêm giỏ cần token | |
| `/categories` | `CategoryBrowse.vue` | Không | |
| `/cart` | `CartView.vue` | Có | |
| `/checkout` | `CheckoutView.vue` | Có | |
| `/orders` | `OrderHistory.vue` | Có | |
| `/orders/:id` | `OrderDetail.vue` | Có | |

**Guard** (`router.beforeEach`): path nằm trong `publicPaths` (`/login /register /forgot-password /reset-password /verify-email /products /categories`) hoặc bắt đầu `/products/` → cho qua; còn lại không có `localStorage.token` → `/login`. Chỉ kiểm tra token tồn tại. Path `/` không có child rỗng → `/` render layout trống khi đã đăng nhập; chưa đăng nhập bị đẩy về `/login`. Không có route 404. Link verify/reset do backend dựng: `<PORTAL_URL>/verify-email?token=…` và `/reset-password?token=…` — `PORTAL_URL` phải trỏ tới origin của app này (`http://localhost:5174` khi dev) [CHƯA CHẮC giá trị thực tế, `.env` backend không được ghi lại].

**Navbar** (`PortalLayout.vue`): User Portal(`/me`), Sản phẩm, Danh mục, Giỏ hàng (+số), Đơn hàng; khi đã login hiện username + đăng xuất; khi chưa login hiện Đăng nhập/Đăng ký (`isLoggedIn` tính **một lần** lúc layout được tạo, không reactive [theo code: `const isLoggedIn = !!localStorage.getItem('token')`]).

## 5. API endpoints mà frontend gọi

Base URL: `http://localhost:8080` (hard-code, `ROOT/src/api.js`). Token tự gắn qua interceptor nếu có (kể cả với API public). Role theo backend:

| Method | Path | Màn hình | Role backend |
|---|---|---|---|
| POST | `/portal/register` `{username,email,password,name,dob}` | PortalRegister | Public |
| POST | `/portal/verify-email` `{token}` | VerifyEmail | Public |
| POST | `/portal/login` `{username,password}` | PortalLogin | Public |
| POST | `/portal/forgot-password` `{email}` | ForgotPassword | Public |
| POST | `/portal/reset-password` `{token,newPassword}` | ResetPassword | Public |
| GET | `/portal/me` | PortalProfile, PortalEditProfile | USER |
| PATCH | `/portal/me` `{name,dob}` | PortalEditProfile | USER |
| PATCH | `/portal/me/password` `{oldPassword,newPassword}` | PortalChangePassword | USER |
| GET | `/portal/products/search?keyword&minPrice&maxPrice&categoryId&page&size=10` | ProductCatalog | Public |
| GET | `/portal/products/{id}` | ProductDetail | Public |
| GET | `/portal/categories` | ProductCatalog, CategoryBrowse | Public |
| GET | `/portal/cart` | PortalLayout (badge), CartView, CheckoutView | USER |
| POST | `/portal/cart` `{productId,quantity}` | ProductDetail | USER |
| PUT | `/portal/cart/{itemId}` `{productId,quantity}` | CartView | USER |
| DELETE | `/portal/cart/{itemId}` | CartView | USER |
| DELETE | `/portal/cart` | CartView | USER |
| POST | `/portal/checkout` `{note}` | CheckoutView | USER |
| GET | `/portal/orders?page&size=10` | OrderHistory | USER |
| GET | `/portal/orders/{id}` | OrderDetail | USER |
| POST | `/portal/orders/{id}/cancel` | OrderDetail | USER |

Tên field response mà view dùng khớp DTO backend (đã đối chiếu `CartItemResponse`: `productName, productPrice, productImageUrl, quantity, subtotal`; `CartResponse`: `items, totalAmount`; `OrderResponse`/`OrderItemResponse`). Endpoint `GET /portal/products` (không search) và `/portal/products/category/{id}` **không** được frontend dùng.

## 6. Database

Không có. Client-side: `localStorage` khóa `token`, `role`, `username` (`PortalLogin.vue`, `api.js`, `PortalLayout.vue`, `PortalProfile.vue`).

## 7. Auth & phân quyền

- **Login** `/portal/login` → lưu `token`, `role`, `username` → `router.push('/me')`. Tài khoản chưa kích hoạt bị backend từ chối 403 và hiển thị `error` của backend.
- **Interceptor 401** (`api.js`): xóa 3 khóa `localStorage` và `window.location.href='/login'`, **trừ** khi URL chứa `/portal/login`, `/portal/me/password`, `/portal/products`, `/portal/categories` (để sai mật khẩu cũ — backend trả 401 — không bị đá ra, và API public không logout).
- **Logout**: xóa khóa + `router.push('/login')` (ở `PortalLayout.vue` và `PortalProfile.vue`).
- **Phân quyền client**: chỉ "có token hay không"; `role` lưu nhưng không dùng. Phân quyền thật ở backend (USER cho `/portal/**` trừ whitelist).
- Thêm vào giỏ khi chưa đăng nhập: `ProductDetail.vue` kiểm tra token, chưa có thì chuyển `/login` (không lưu lại trang để quay về [theo code: không có redirect query]).
- Quên mật khẩu: UI luôn hiện trạng thái "đã gửi" khi API thành công (backend trả message trung tính).

## 8. Tích hợp ngoài

- Chỉ backend `http://localhost:8080`. Email xác nhận/đặt lại mật khẩu do backend gửi (Mailgun) và link trỏ về `/verify-email` & `/reset-password` của app này.
- Ảnh sản phẩm hiển thị từ `imageUrl` do backend trả (URL tuyệt đối `http://localhost:8080/uploads/...` do admin-portal ghi vào DB).
- Không analytics/CDN/bên thứ ba.

## 9. Business rules & validation ở frontend

- **Đăng ký**: các input `required`; email `type=email`; mật khẩu `minlength=6`; ngày sinh `type=date`. Thành công → thông báo "Kiểm tra email để kích hoạt tài khoản" (không tự đăng nhập). Backend còn kiểm tra dob phải ở quá khứ, username/email duy nhất.
- **Đổi / đặt lại mật khẩu**: `minlength=6`, phải trùng ô xác nhận (kiểm tra bằng JS); sau reset → `/login?message=...`.
- **Sửa hồ sơ**: chỉ gửi `name`, `dob` (username/email chỉ hiển thị).
- **Chi tiết sản phẩm**: số lượng `min=1`, `max=stock`; nút bị khóa và hiện "Hết hàng" khi `stock === 0`.
- **Giỏ**: input số lượng `min=1`; đổi số lượng gọi `PUT` rồi tải lại giỏ + badge; lỗi (vd "Không đủ hàng trong kho") hiển thị từ backend. Xác nhận `confirm()` trước khi xóa.
- **Checkout**: nếu giỏ rỗng → chuyển `/products`; ghi chú tùy chọn; không có bước thanh toán/địa chỉ giao hàng.
- **Đơn**: nút "Hủy đơn" chỉ hiện khi `PENDING` (khớp backend). Màu trạng thái: PENDING `#f0ad4e`, CONFIRMED `#28a745`, còn lại `#dc3545`.
- **Tìm kiếm**: giá `min=0`; khi đổi bộ lọc reset về trang 0; size cố định 10.
- Hiển thị tiền: VND (`utils/format.js`).

## 10. Biến môi trường / config

- **Không có biến môi trường** (không `.env*`, không `import.meta.env.VITE_*`; chỉ `BASE_URL` mặc định Vite trong `router/index.js`).
- Hard-code: `baseURL=http://localhost:8080` (`api.js`); cổng dev `5174` (`vite.config.js`); page size 10; khóa `localStorage`.
- Backend phải đặt `PORTAL_URL` = origin của app này, và CORS backend đang chỉ cho `localhost:5173/5174` (`user-management-system/.../config/WebConfig.java`) — nên 5174 khớp với app này, 5173 là cổng mặc định của admin-portal [CHƯA CHẮC cho admin-portal vì nó không đặt `server.port`].

## 11. Nợ kỹ thuật, rủi ro, thiếu test

**Bảo mật / đúng đắn**
- JWT trong `localStorage` (rủi ro XSS). Guard chỉ kiểm tra token tồn tại; token hết hạn (24h) chỉ phát hiện khi API trả 401. Không refresh/revoke.
- Token trong URL (`?token=`) cho verify/reset: bị lưu lịch sử trình duyệt/log; token backend dùng lại được trong hạn (xem tài liệu backend).
- `isLoggedIn` trong `PortalLayout` không reactive: sau khi login bằng `router.push('/me')` layout (nếu đã được tạo) có thể không cập nhật navbar/badge cho tới khi tải lại trang [CHƯA CHẮC — phụ thuộc layout được tạo lại hay không; `/login` nằm ngoài layout nên có thể ổn].
- `loadCartCount` trong `PortalLayout` không có try/catch; với người đã login nhưng API lỗi → lỗi chưa xử lý ở `onMounted`; trên trang public với token hết hạn gọi `/portal/cart` → 401 → bị đá ra `/login` ngay cả khi chỉ xem sản phẩm [CHƯA CHẮC].
- Một số view (Cart, Checkout, OrderDetail) không thấy try/catch quanh lời gọi tải dữ liệu / hủy đơn (`OrderDetail.cancelOrder`, `loadOrder`) → lỗi API có thể không hiển thị cho người dùng [CHƯA CHẮC — theo bản đã lọc dòng khi đọc].
- Race stock: backend không giữ chỗ; UI chỉ chặn bằng `max=stock` tại thời điểm tải trang.

**Chất lượng / bảo trì**
- Style inline lặp; không design system; code trùng lặp mẫu try/catch/loading ở mọi view; không composable/service/store.
- `baseURL` hard-code; không phân tách dev/prod.
- Không có route 404, `/` trống khi đã login.
- Cùng bộ phụ thuộc rất mới (Vite 8, vue-router 5, Node ≥22.18) — [CHƯA CHẮC] độ ổn định; axios range `^1.7.9` nhưng cài 1.20.0.
- `README.md` là template `create-vue`; `index.html` chưa kiểm tra title [CHƯA CHẮC — không đọc nội dung].
- `.postman/` và `postman/` là metadata workspace, không dùng trong build.
- Branch `user-portal-week16` (dự án học tập theo tuần) [theo `git branch`].

**Test**: không có test nào (không framework, không script `test`), không CI, không ESLint/Prettier.
