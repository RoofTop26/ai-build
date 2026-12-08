# Tài liệu legacy: admin-portal (frontend back-office)

> Phạm vi: chỉ đọc code thật (`package.json`, `vite.config.js`, `src/**`, `index.html`, `.gitignore`, `.vscode/extensions.json`, metadata git). Không sửa code. Không có secret nào trong project này.
> Quy ước: `ROOT` = `admin-portal/`. `[CHƯA CHẮC]` = suy luận, chưa chạy thử.
> Backend tương ứng: xem `docs/legacy/user-management-system.md` (các endpoint `/admin/**`).

---

## 1. Tech stack

| Hạng mục | Giá trị | Bằng chứng |
|---|---|---|
| Ngôn ngữ | JavaScript (ES modules, `"type": "module"`), SFC `<script setup>`. Không TypeScript | `ROOT/package.json`, `ROOT/src/**` |
| Framework | **Vue 3** `^3.5.42` (cài thực tế 3.5.42) | `ROOT/package.json`, `node_modules/vue/package.json` |
| Router | **vue-router** `^5.3.1` (cài 5.3.1), `createWebHistory` | `ROOT/package.json`, `ROOT/src/router/index.js` |
| HTTP | **axios** `^1.20.0` (cài 1.20.0) | `ROOT/package.json`, `ROOT/src/api.js` |
| Build tool | **Vite** `^8.2.2` (cài 8.3.0), `@vitejs/plugin-vue` `^6.0.8`, `vite-plugin-vue-devtools` `^8.2.1` | `ROOT/package.json`, `ROOT/vite.config.js` |
| Node | `engines`: `^22.18.0 \|\| >=24.12.0` | `ROOT/package.json` |
| UI lib / CSS | **Không có** (không Element/Tailwind/Bootstrap); style inline trong template | `ROOT/src/**/*.vue` |
| State management | **Không có** Pinia/Vuex; token lưu `localStorage` | `ROOT/src/api.js` |
| Lint/format/test | **Không có** ESLint, Prettier, Vitest/Cypress (không có script/devDependency) | `ROOT/package.json` |
| Database / cache | Không (frontend thuần) | — |
| Docker / CI-CD | **Không có** | `git ls-files` (không có Dockerfile, `.github`) |

Scripts: `dev` (`vite`), `build` (`vite build`), `preview` (`vite preview`). Alias `@` → `src` (`vite.config.js`, `jsconfig.json`). Mọi `import` trong code thực tế dùng đường dẫn tương đối, không dùng alias.

## 2. Kiến trúc & cấu trúc thư mục

SPA Vue 3, một lớp gọi API tập trung (`api.js`), không có tầng store/service riêng — mỗi view gọi `apiClient` trực tiếp.

```
ROOT
├── index.html                 (title còn mặc định "Vite App", lang rỗng)
├── vite.config.js, jsconfig.json, package.json
├── public/favicon.ico
└── src/
    ├── main.js                (createApp + router)
    ├── App.vue                (<router-view/>)
    ├── api.js                 (axios instance + interceptors)
    ├── router/index.js        (routes + guard)
    ├── layouts/AdminLayout.vue (navbar + <router-view/>)
    ├── components/Pagination.vue
    ├── utils/format.js        (formatPrice → VND)
    └── views/                 (17 view: Home, Login, Dashboard, Admin×3, User×3, Category×3, Product×3, Order×2)
```
Lazy-load (`() => import(...)`) cho mọi view trừ Home, Login, Dashboard. `README.md` là template mặc định của `create-vue`, không chứa thông tin dự án.

## 3. Tính năng theo module

- **Đăng nhập admin** (`LoginView.vue`): username/password → lưu token/role/username vào `localStorage`.
- **Dashboard** (`AdminDashboard.vue`): doanh thu, số đơn chờ, tổng user, tổng sản phẩm, đơn theo trạng thái (PENDING/CONFIRMED/CANCELLED), bảng top sản phẩm bán chạy.
- **Quản lý Admin** (`AdminList/Create/Edit.vue`): danh sách, tạo, sửa (username; mật khẩu tùy chọn), xóa.
- **Quản lý User** (`UserList/Create/Edit.vue`): danh sách phân trang (size 10), tạo, sửa (name/dob/status), xóa.
- **Danh mục** (`CategoryList/Create/Edit.vue`): CRUD; báo lỗi riêng khi xóa danh mục còn sản phẩm (HTTP 409).
- **Sản phẩm** (`ProductList/Create/Edit.vue`): danh sách phân trang + tìm theo keyword + lọc danh mục; tạo/sửa; **upload ảnh** (chọn file → upload → tự điền `imageUrl`); xóa.
- **Đơn hàng** (`OrderList.vue`, `OrderDetail.vue`): danh sách phân trang, xem chi tiết, nút **Xác nhận** (chỉ khi PENDING), nút **Hủy** (khi không phải CANCELLED).
- **Điều hướng** (`AdminLayout.vue`): navbar: Admin Portal(dashboard) / Quản lý Admin / Quản lý User / Danh mục / Sản phẩm / Đơn hàng + tên user + Đăng xuất.

## 4. Màn hình / route frontend

`ROOT/src/router/index.js`

| Route | Name | View | Layout | Ghi chú |
|---|---|---|---|---|
| `/` | home | `HomeView.vue` | — | Trang chào + nút tới `/login` |
| `/login` | login | `LoginView.vue` | — | Không cần token |
| `/dashboard` | dashboard | `AdminDashboard.vue` | AdminLayout | `GET /admin/statistics` |
| `/admins` | admins | `AdminList.vue` | AdminLayout | |
| `/admins/create` | admin-create | `AdminCreate.vue` | AdminLayout | |
| `/admins/:id/edit` | admin-edit | `AdminEdit.vue` | AdminLayout | |
| `/users` | users | `UserList.vue` | AdminLayout | phân trang |
| `/users/create` | user-create | `UserCreate.vue` | AdminLayout | |
| `/users/:id/edit` | user-edit | `UserEdit.vue` | AdminLayout | |
| `/categories`, `/categories/create`, `/categories/:id/edit` | categories / category-create / category-edit | `Category*.vue` | AdminLayout | |
| `/products`, `/products/create`, `/products/:id/edit` | products / product-create / product-edit | `Product*.vue` | AdminLayout | |
| `/orders`, `/orders/:id` | orders / order-detail | `OrderList.vue`, `OrderDetail.vue` | AdminLayout | |

**Route guard** (`router.beforeEach`): mọi path khác `/login` mà không có `localStorage.token` → redirect `/login`. Lưu ý: path `/` cũng bị redirect khi chưa đăng nhập → `HomeView` thực tế chỉ thấy khi đã có token. Guard chỉ kiểm tra token **tồn tại**, không kiểm tra hạn/role. Không có route 404 (catch-all).

Thành phần dùng chung: `components/Pagination.vue` (props `currentPage` 0-based, `totalPages`; emit `page-change`).

## 5. API endpoints mà frontend gọi

Base URL: `http://localhost:8080` (hard-code, `ROOT/src/api.js`). Mọi call dưới `/admin/**` (trừ login) yêu cầu `Authorization: Bearer <token>` tự gắn bởi interceptor. Role yêu cầu theo backend: **ADMIN**.

| Method | Path | Màn hình gọi | Chức năng |
|---|---|---|---|
| POST | `/admin/login` | LoginView | Đăng nhập (public) |
| GET | `/admin/statistics` | AdminDashboard | Thống kê |
| GET | `/admin/admins` | AdminList | Danh sách admin |
| GET | `/admin/admins/{id}` | AdminEdit | Chi tiết |
| POST | `/admin/admins` | AdminCreate | Tạo admin |
| PATCH | `/admin/admins/{id}` | AdminEdit | Sửa username, (password nếu nhập) |
| DELETE | `/admin/admins/{id}` | AdminList | Xóa |
| GET | `/admin/users?page&size=10` | UserList | Danh sách |
| GET | `/admin/users/{id}` | UserEdit | Chi tiết |
| POST | `/admin/users` | UserCreate | Tạo `{username,password,name,dob,status}` |
| PUT | `/admin/users/{id}` | UserEdit | Sửa `{name,dob,status}` |
| DELETE | `/admin/users/{id}` | UserList | Xóa |
| GET | `/admin/categories` | CategoryList, ProductList/Create/Edit | Danh sách |
| GET | `/admin/categories/{id}` | CategoryEdit | Chi tiết |
| POST | `/admin/categories` | CategoryCreate | Tạo |
| PUT | `/admin/categories/{id}` | CategoryEdit | Sửa |
| DELETE | `/admin/categories/{id}` | CategoryList | Xóa |
| GET | `/admin/products/search?keyword&categoryId&page&size=10` | ProductList | Tìm/lọc |
| GET | `/admin/products/{id}` | ProductEdit | Chi tiết |
| POST | `/admin/products/upload-image` (multipart `file`) | ProductCreate/Edit | Upload ảnh |
| POST | `/admin/products` | ProductCreate | Tạo |
| PUT | `/admin/products/{id}` | ProductEdit | Sửa |
| DELETE | `/admin/products/{id}` | ProductList | Xóa |
| GET | `/admin/orders?page&size=10` | OrderList | Danh sách |
| GET | `/admin/orders/{id}` | OrderDetail | Chi tiết |
| PATCH | `/admin/orders/{id}/confirm` | OrderList | Xác nhận |
| PATCH | `/admin/orders/{id}/cancel` | OrderList | Hủy |

Project này **không tự cung cấp** endpoint nào (không có server).

## 6. Database

Không có. Dữ liệu client-side duy nhất: 3 khóa `localStorage` — `token`, `role`, `username` (`ROOT/src/views/LoginView.vue`, `ROOT/src/api.js`, `ROOT/src/layouts/AdminLayout.vue`).

## 7. Auth & phân quyền

- **Login**: `POST /admin/login` → lưu `token`, `role`, `username` vào `localStorage`, chuyển `/dashboard` (`LoginView.vue`).
- **Gắn token**: request interceptor thêm `Authorization: Bearer <token>` nếu có (`api.js`).
- **Hết hạn/không hợp lệ**: response interceptor — khi HTTP **401** và request **không phải** `/admin/login` → xóa 3 khóa `localStorage`, `window.location.href = '/login'` (`api.js`).
- **Logout**: xóa 3 khóa, `router.push('/login')` (`AdminLayout.vue`). Không gọi API logout (backend cũng không có).
- **Phân quyền phía client**: chỉ guard "có token hay chưa". `role` được lưu nhưng **không bao giờ đọc** để kiểm soát route/UI. Không có phân biệt quyền giữa các admin. Phân quyền thật dựa hoàn toàn vào backend (403 nếu không phải ADMIN).
- Lỗi 403 chỉ được xử lý đặc biệt ở `AdminList.vue` (hiện thông báo "Không thể xóa chính mình"); các view khác hiển thị `error` từ backend.

## 8. Tích hợp ngoài

- Chỉ backend `http://localhost:8080` (user-management-system) qua axios.
- Ảnh sản phẩm: sau upload, `imageUrl` = `baseURL + response.url` (URL tuyệt đối tới `http://localhost:8080/uploads/products/...`) rồi lưu vào DB sản phẩm (`ProductCreate.vue`, `ProductEdit.vue`).
- Không có analytics, CDN, font, SSO, bên thứ ba nào khác (`index.html` không nhúng script ngoài).

## 9. Business rules & validation ở frontend

Frontend gần như **không validate** — dựa vào backend và thuộc tính HTML [CHƯA CHẮC về attribute `required`/`type` trong từng input vì chỉ đối chiếu nhãn form, chưa soi từng thẻ input].
- Xác nhận `confirm()` trước khi xóa (admin/user/category/product) và trước xác nhận/hủy đơn.
- Nút **Xác nhận** đơn chỉ hiện khi `PENDING`; nút **Hủy** hiện khi `status !== 'CANCELLED'` (khớp rule backend: admin hủy được PENDING/CONFIRMED) (`OrderList.vue`).
- Khi xóa danh mục: HTTP 409 → "Danh mục đang có sản phẩm, không thể xóa" (`CategoryList.vue`).
- `AdminEdit.vue`: chỉ gửi `password` nếu người dùng nhập (không rỗng); dùng PATCH.
- `UserEdit.vue`: không cho sửa username/password/email (chỉ name, dob, status).
- Phân trang: 0-based, `size=10` cố định; Pagination hiển thị toàn bộ số trang (không rút gọn).
- Hiển thị giá: `Intl.NumberFormat('vi-VN', VND)` (`utils/format.js`).
- Trạng thái đơn hiển thị bằng badge màu (PENDING vàng, CONFIRMED xanh; CANCELLED có nhánh còn lại [CHƯA CHẮC màu]).
- Giá/tồn kho gửi dạng chuỗi từ `ref('')` (không ép kiểu số) — backend tự parse.

## 10. Biến môi trường / config

- **Không dùng biến môi trường nào.** Không có `.env*`, không có `import.meta.env.VITE_*`; chỉ `import.meta.env.BASE_URL` (mặc định Vite) trong `router/index.js`.
- Giá trị hard-code cần cấu hình lại khi deploy: `baseURL = 'http://localhost:8080'` (`api.js`); page size 10 (nhiều view); tên khóa `localStorage`.
- Không có `server.port`/proxy trong `vite.config.js` → dùng cổng mặc định Vite (5173) [CHƯA CHẮC cổng thực tế khi chạy]; backend cho phép CORS `5173` và `5174` (`user-management-system/.../config/WebConfig.java`).
- Không có profile dev/prod, không có file cấu hình build theo môi trường.

## 11. Nợ kỹ thuật, rủi ro, thiếu test

**Bảo mật**
- JWT lưu trong `localStorage` → rủi ro bị lấy khi có XSS. Không có CSP.
- Guard chỉ kiểm tra token tồn tại; token hết hạn chỉ phát hiện khi một API trả 401 (token hợp lệ 24h theo backend). `role` lưu nhưng không dùng.
- `AdminCreate.vue` gọi `POST /admin/admins`; backend cho endpoint này **public** (xem tài liệu backend) nên màn hình này không thật sự được bảo vệ ở tầng API.
- Mật khẩu admin không có yêu cầu độ mạnh ở UI.

**Chất lượng / bảo trì**
- Toàn bộ style inline, lặp lại rất nhiều (màu `#42b883`, bảng, badge) — không có CSS dùng chung/design system.
- Lặp code: các cặp Create/Edit (ProductCreate/Edit có `handleUpload`, `fetchCategories` nhân đôi), khối loading/error/try-catch lặp ở mọi view. Không có composable/service.
- Biến `loading`/`submitting` khai báo nhiều nơi; một số view (Category/Product/Order) không rõ có tắt `loading` đúng cách [CHƯA CHẮC — đã lọc dòng khi đọc].
- `baseURL` hard-code, không env.
- Không có route 404; `HomeView` gần như không truy cập được khi chưa login do guard.
- `index.html`: `<title>Vite App</title>`, `lang=""`. `README.md` là template mặc định.
- Dùng `confirm()`/`window.location.href` (reload cả trang) thay vì UI/router.
- `UserList.vue` không reset `loading=false` ở nhánh lỗi rõ ràng — [CHƯA CHẮC].
- Sau khi xóa phần tử cuối của trang cuối, không điều chỉnh `currentPage` (có thể hiện trang rỗng) [CHƯA CHẮC].
- Upload ảnh: không hiển thị preview, không kiểm tra loại/size phía client (backend giới hạn jpg/png/webp, 5MB).
- Phụ thuộc rất mới: Vite 8, vue-router 5, Node ≥22.18 — [CHƯA CHẮC] mức ổn định/LTS.
- `.gitignore` chặn `.vscode/*` (trừ `extensions.json`), `node_modules`, `dist`.
- Git: branch `admin-portal-week16` (dự án học tập theo tuần) [theo `git branch`].

**Test**: **không có test nào** (không framework, không script `test`). Không CI.
