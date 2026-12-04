---
id: "spec-role-interface-visibility"
project: "wxxm"
status: "active"
version: 1
enforcement: "BLOCK"
created: "2026-12-04T11:04:11+08:00"
updated: "2026-12-04T11:04:11+08:00"
scope: ["frontend/src"]
source: "2026-12-04 用户要求，各角色缺少对应权限时隐藏该界面"
check: ""
supersedes: null
mirror_of: null
---
# 角色工作区按有效权限显示

## 必须
- 菜单、分区及写操作按实际授权显示；直接访问受限前端页面时进入可用工作区；后端独立校验角色权限及数据范围。

## 禁止
- 以无权提示、禁用按钮或空白卡片代替未授权的业务入口。
