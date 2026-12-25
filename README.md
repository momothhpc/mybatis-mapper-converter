# mapper-mssql-2-postgres

Tool console (Java 17) sửa SQL trong mapper XML của MyBatis khi đổi database. Chạy trên máy dev, sửa ngay trong một folder làm việc.

Database nguồn và đích chọn từ danh sách: SQL Server, PostgreSQL, MySQL, MariaDB, Oracle. Hiện chỉ cặp **SQL Server → PostgreSQL** có bộ quy tắc; cặp khác chọn được nhưng tool từ chối chạy, không sửa file nào.

Tool không kết nối DB nào. Để kiểm câu SQL sau khi sửa, tool tự bật một PostgreSQL tạm trên máy rồi tắt đi.

## Build

Cần Java 17 và Maven.

```powershell
mvn clean verify
```

File chạy: `target/mapper-mssql-2-postgres.jar`.

## Chạy bằng menu

Double-click `mapper-mssql-2-postgres.cmd`. Máy đã gắn đuôi `.jar` với Java thì double-click thẳng vào file jar cũng được. Hoặc gõ lệnh:

```powershell
java -jar target/mapper-mssql-2-postgres.jar
```

| Số | Việc |
|---|---|
| 1 | Quét thử: ra báo cáo, không sửa file nào |
| 2 | Sửa mapper ngay trong folder làm việc: cho tạo nhánh git mới, kiểm xong mới hỏi có ghi không |
| 3 | Mở báo cáo gần nhất |
| 4 | Chọn database nguồn và đích |
| 5 | Chọn folder làm việc và module trong đó; mỗi module có kèm số mapper, số câu và số câu gọi stored procedure |
| 6 | Cấu hình: file `V1__tables.sql`, thư mục báo cáo, file quy tắc, bật tắt kiểm bằng PostgreSQL |
| 7 | Đồng bộ code mới từ nhánh của database nguồn, xem mục dưới |

Lựa chọn được nhớ ở `<thư mục user>/mapper-mssql-2-postgres/settings.yml`, báo cáo mặc định nằm ở `reports/` cạnh file đó.

Tool từ chối sửa khi mapper sắp sửa còn thay đổi chưa commit, để luôn xem lại được bằng `git diff` và quay lại được. Chạy lại nhiều lần không sửa chồng lên nhau.

## Vừa làm task trên SQL Server, vừa giữ nhánh PostgreSQL

Mục 7 dùng ba nhánh:

| Nhánh | Ai ghi |
|---|---|
| Nhánh SQL Server đang làm | Mọi người, như bình thường |
| `postgresql-auto` | Chỉ tool: code mới nhất của nhánh trên, convert lại từ đầu |
| `postgresql` | Nhận merge từ `postgresql-auto`; mọi chỗ sửa tay nằm ở đây |

Tên nhánh và folder do người dùng chọn; bảng trên là gợi ý mặc định. Nhánh `postgresql` nằm ở folder riêng cạnh project (`git worktree`), nên folder đang làm việc không bị chuyển nhánh hay sửa file.

- Đừng merge thẳng nhánh SQL Server vào `postgresql`: các câu mới lọt vào mà chưa được convert, git không báo gì.
- Chỉ lấy phần đã commit trên máy này. Tool không fetch và không push.
- Xung đột chỉ xảy ra ở câu vừa sửa tay vừa đổi bên SQL Server. Tool dừng lại, liệt kê file, dòng và id của câu. Gỡ trong folder riêng, `git add`, `git commit`, rồi chạy lại mục 7 để kiểm.
- Convert lỗi giữa chừng thì các nhánh giữ nguyên như trước khi chạy.
- Làm tiếp ở máy khác: push cả hai nhánh `postgresql` và `postgresql-auto`, sang máy kia `git fetch` rồi chạy mục 7.

## Chạy bằng lệnh

Dành cho script. `scan` chỉ xem, `convert` sửa thẳng vào source:

```powershell
java -jar target/mapper-mssql-2-postgres.jar scan --source <thư mục module>
```

| Tùy chọn | Ý nghĩa |
|---|---|
| `--from`, `--to` | Database nguồn và đích, mặc định `SQL_SERVER` và `POSTGRESQL` |
| `--source` | Thư mục module, lặp lại được để chạy nhiều module |
| `--out` | Nơi ghi báo cáo, mặc định `reports/`; mỗi lần chạy một thư mục con |
| `--schema` | File `V1__tables.sql` do tool chuyển data sinh ra. Có file này thì kiểm cả tên cột và kiểu dữ liệu |
| `--config` | File quy tắc thay cho `conversion.yml` trong jar |
| `--skip-check` | Không bật PostgreSQL để kiểm |
| `--force` | (`convert`) Bỏ qua kiểm tra thay đổi chưa commit |

## Báo cáo

`report.html` có các phần:

- **Sửa tay**: tool không sửa, có gợi ý cách viết lại.
- **PostgreSQL từ chối sau khi sửa**: câu còn lỗi cú pháp, hoặc sai kiểu khi có `--schema`.
- **Dễ chậm khi dữ liệu lớn**: chạy đúng nhưng chậm trên PostgreSQL, xem mục dưới.
- **Cột tìm bằng LIKE '%từ%'**: kèm `suggested-indexes.sql` có sẵn câu tạo index `pg_trgm`, tất cả để trong chú thích.
- **Cần xem lại**: chạy được nhưng kết quả có thể khác SQL Server.
- **Ngoài mapper**: driver, URL, delegate của Quartz. Báo cáo chỉ ghi vị trí, không chép nội dung dòng vì có thể chứa mật khẩu.
- **Đã tự sửa**: trước và sau của từng chỗ.

`findings.csv` là cùng dữ liệu, mở bằng Excel.

## Hiệu năng

Đo trên PostgreSQL 17, bảng 2 triệu dòng, máy dev:

| Kiểu câu | Trước | Sau khi sửa |
|---|---|---|
| `WITH ... ROW_NUMBER() ... BETWEEN`, trang 1, có index đúng thứ tự | 551 ms | `LIMIT/OFFSET`: 0,1 ms |
| `OFFSET` 600.000 dòng, có index | 816 ms | keyset: 0,1 ms |
| `count(1)` cho mỗi lần lật trang | 284 ms | đếm có trần 10.001 dòng: 8 ms |
| `NOT IN (SELECT ...)`, 220 nghìn x 2 triệu dòng | quá 90 giây | `NOT EXISTS`: 793 ms |
| `COALESCE(cột, '') = x` | 301 ms | cột trần, có index: dưới 0,1 ms |
| `LIKE '%từ%'` | 326 ms | index `pg_trgm`: 6 ms |

- Tool tự đổi phân trang `ROW_NUMBER` sang `LIMIT/OFFSET` khi chắc kết quả không đổi, và thêm `ctid` của các bảng vào cuối `ORDER BY`. Thiếu cột duy nhất đó, các dòng trùng giá trị sẽ bị lặp hoặc mất giữa các trang.
- Các kiểu còn lại chỉ được báo, vì cách sửa phụ thuộc dữ liệu và màn hình.
- Index `pg_trgm` chưa được thử với cột `COLLATE ci` trên PostgreSQL 18: chạy `EXPLAIN` trước khi dùng.

## Những gì tool không thấy

- Kết quả câu SQL có giống nhau không: phải chạy cùng dữ liệu trên hai DB rồi so.
- So sánh cột `boolean` với số, `COALESCE` khác kiểu: chỉ thấy khi có `--schema`.
- `ORDER BY` trên cột có NULL: SQL Server xếp NULL nhỏ nhất, PostgreSQL xếp lớn nhất.
- Bảng nào lớn, index nào đang có: tool đọc source, không đọc DB thật.
- SQL ghép trong code Java rồi truyền vào qua `${...}`.

## Cho người sửa tool

- `database/`: danh sách database và các cặp đã có bộ quy tắc. Thêm cặp mới cần quy tắc, cách kiểm và file quy tắc riêng rồi mới khai trong `DatabaseConversion`.
- `src/main/resources/conversion.yml`: tên hàm, kiểu dữ liệu, `jdbcType`, các cú pháp chỉ báo cáo, hàm bọc cột, và quy ước riêng của project (`paged-parameter`, `check-substitutions`). Project khác thì chép file này ra, sửa rồi chọn ở menu 6. Bảng kiểu phải khớp `type-mapping.yml` của tool chuyển data.
- `rule/`: mỗi lớp một loại sửa. Quy tắc chỉ thêm các đoạn sửa nhỏ trên text gốc, nên phần còn lại của file giữ nguyên từng ký tự.
- `performance/`: `RowNumberPagingRule` chạy lượt hai, trên text đã là PostgreSQL; `SlowQueryFinder` tìm trên câu đã ghép đủ mảnh `<sql>` và bỏ câu không có code Java gọi.
- `sync/BranchSync`: mỗi lần chạy tạo một commit trên nhánh auto, cha cuối của commit đó là commit nguồn. Đừng đổi điều này: tool dựa vào nó để biết lần trước đã lấy tới đâu.
- `menu/`: menu console; `cli/`: lệnh cho script; cả hai gọi `run/ConversionRun`.
- `check/PostgresChecker`: câu động được ghép theo nhiều tổ hợp điều kiện; câu tính là qua khi mọi nhánh nằm trong ít nhất một tổ hợp được chấp nhận.
- Trên Windows dùng PostgreSQL 17 vì bản 18 nhúng crash khi khởi tạo; máy khác dùng 18.
