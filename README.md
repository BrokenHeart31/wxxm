# 数码设备售后维修与质保追溯平台

维修人员可以按序列号找到设备，查看历次故障、换件记录和保修依据。每次送修对应一张工单，从接机到交付保留操作人、时间和处理结果。

## 业务流程

| 环节 | 工作内容 |
| --- | --- |
| 受理 | 查询客户与设备档案，登记故障现象，核对是否已有在修工单 |
| 诊断 | 查看手机、平板或笔记本的部件结构，标记故障位置，查阅维修资料并提交诊断 |
| 保修与报价 | 核对保修凭证，记录裁决依据，向客户确认报价 |
| 维修与质检 | 记录配件使用，逐项质检，返修后保留上一轮结论 |
| 交付与售后 | 核对应收和签收凭证，查询报告、返修及退款记录 |

知识助手提供带出处的参考资料和待确认的建议。保修资格、金额、库存和质检结论由业务规则及授权人员处理。

## 本地运行

前端采用 Vue 3、TypeScript 和 Vite，后端采用 Spring Boot 和 MyBatis-Plus，数据存储使用 MySQL 8。首次部署请按[环境配置](docs/governance/environment-setup.md)准备 JDK、数据库账号和环境变量。迁移和演示数据操作见[数据库手册](db/README.md)。

在仓库根目录构建后端，启动前确认数据库连接和签名密钥已配置。

```bash
cd backend
mvn -B -DskipTests package
java -jar target/wxxm-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev
```

另开终端，从仓库根目录启动前端。

```bash
cd frontend
pnpm install --frozen-lockfile
pnpm run dev
```

访问 [维修台](http://127.0.0.1:5174/login)。开发服务器将 `/api` 转发至本机 8081 端口。

### 设备结构

通过工单的「设备结构」或设备档案的「3D 结构」查看部件。三维模型单独分发，按[资产恢复说明](tools/release/README.md)安装并校验。缺少模型时可使用二维部件清单。

## 验证

以下命令均从仓库根目录执行。数据库集成测试和浏览器写入测试使用独立测试库。

```bash
mvn -B -f backend/pom.xml test
pnpm --dir frontend run typecheck
pnpm --dir frontend run lint
pnpm --dir frontend run test
pnpm --dir frontend run build
```

安装三维资产后，可执行 `pnpm --dir frontend run build:release` 校验发布包。

## 开发参考

- [领域模型与状态机](docs/design/07-domain-arch.md)
- [接口契约](docs/api/api-spec.md)
- [数据库表与生命周期](docs/design/db-table-lifecycle.md)
- [模型来源与授权](resource/models/README.md)
- [架构决策](DECISIONS.md)

## 导出源码

`git archive --format=zip --output=../wxxm-source.zip HEAD` 导出当前提交的源码、测试、配置和开发文档。导出包省略协作记录与历次验收产物。需要开发历史和仓库自检脚本的完整环境时，请使用 Git 克隆。
