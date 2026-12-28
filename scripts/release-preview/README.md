# ERP Next 开发预览版（禁止用于生产）

Ubuntu / WSL 或 Debian，普通 Linux 用户执行：bash deploy.sh

首次检测并安装缺少的 Java 17 JRE、Nginx、PostgreSQL 17、Python 3、curl 等运行依赖，必要时需要 sudo。无需 Docker、Maven、Node.js、npm 或源码。

## 每次部署的固定流程

始终使用同一个私有 PostgreSQL 集群和同一个数据库名 erp_next：

1. 连接本工具管理的 PostgreSQL 17 实例。
2. 终止 erp_next 的现有连接。
3. 执行 DROP DATABASE IF EXISTS erp_next WITH (FORCE)。
4. 创建同名 erp_next 数据库并执行当前 Release 唯一完整的 db/schema.sql。
5. 覆盖 API JAR，停止旧 API 后直接启动新版 Java 服务。
6. 覆盖 Nginx 静态文件目录，检查配置，然后 reload 现有 Nginx master；首次部署才启动 Nginx。
7. 清空预览附件目录，初始化 admin 并验证登录。

只删除本工具私有 PostgreSQL 实例中的 erp_next，不删除 PostgreSQL 集群、不删除其他数据库、不连接系统默认 PostgreSQL 端口、不接触旧 MySQL/旧生产库。PostgreSQL 服务在部署间保持运行。附件每次部署清空。

## 进程与并发

部署入口使用固定状态目录中的文件锁。再次运行 bash deploy.sh 时，会识别并终止持有该锁的旧部署脚本，再开始新部署。服务进程使用 PID、内核启动时间、UID、真实可执行文件和专属 JAR/PID 文件识别；无法确认归属时拒绝发送信号，避免误杀其他服务。

## 访问与管理

状态目录：~/.local/share/zjerp-native-preview。默认端口：PostgreSQL 55439、API 8090、Web 8089，全部绑定 127.0.0.1。首次运行前如其他程序占用端口，请先停止对应服务。首次运行前可通过 ERP_PREVIEW_WEB_PORT、ERP_PREVIEW_API_PORT、ERP_PREVIEW_DB_PORT 设置端口，之后保存在状态目录中。

访问 http://localhost:8089/next.html，账号 admin，密码 123456。只使用虚拟测试资料，不要放入真实身份证件或合同，不要对外开放端口。

常用命令：
- bash deploy.sh status
- bash deploy.sh logs
- bash deploy.sh stop
- bash deploy.sh

stop 会停止本工具管理的 Nginx、API 和 PostgreSQL 服务，但保留 PostgreSQL 集群文件；下次 start 只重建同名 erp_next 数据库。本包仅用于开发预览，不提供正式生产部署或生产数据迁移功能。

### v2.2.3 已有 ERP Next 的维保卡升级

在已有 ERP Next 实例切换 API 前，先备份并由数据库所有者在维护窗口执行
`psql -v ON_ERROR_STOP=1 -d erp_next -f db/upgrade-v2.2.3.sql`。
脚本仅增加登记历史表、文件变更触发器和本期视图，事务失败可重试。
新装已包含这些对象。已有实例不要重跑初始化 schema 或预览安装程序。
重新生成或替换会记录旧文件标识、摘要和打印邮寄状态，旧 PDF 按原清理规则处理。
删除整张维保卡会连同其登记历史删除。本期按项目服务起止日期匹配，取同一期最新创建的卡。

### 其他技术服务多编号：已有 ERP Next 数据库
本功能使用项目服务编号表及按服务关联的交付记录。已有实例先备份，停旧 API，在维护窗口中以数据库所有者按顺序执行未应用的交付/技术项目升级脚本，最后执行：
```sh
psql -v ON_ERROR_STOP=1 -d erp_next -f db/upgrade-project-service-numbers.sql
```
这一脚本可重跑，旧档案逐项目保留原编号、服务类别与关联，既不合并同名项目，也不重发编号；已有交付归入原项目服务。新装的完整 schema 已包含这些对象。首次写入多服务数据后，不要直接切回只识别主编号的旧 API；如需回滚，应使用升级前备份和相应旧版本。不要对生产库运行预览部署程序。
