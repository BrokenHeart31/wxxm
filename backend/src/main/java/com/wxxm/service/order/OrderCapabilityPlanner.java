package com.wxxm.service.order;

import com.wxxm.domain.order.OrderAction;
import com.wxxm.domain.order.OrderStateMachine;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.vo.ActionCapabilityVO;
import com.wxxm.vo.OrderCapabilityVO;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 操作能力计划（`ROUND-2` / 七）：把"状态 + 权限 + 前置条件"合成一份前端可直接渲染的计划。
 *
 * <p><b>纯函数</b>：不读库、不读请求、无 Spring 依赖，事实由调用方一次性查好后传入
 * （`AGENTS §7.2.5`）。因此"这个按钮为什么不能点"可以在单测里逐条钉死。
 *
 * <p><b>为什么不复用 `OrderActionService` 的前置校验</b>：那里是**执行**路径
 * （顺序、事务、报错码都不同），这里要的是**展示**路径（一次给全、每条都能解释）。
 * 强行复用会让"检查一遍"变成"再跑一遍业务"，既慢又容易与执行结果不一致。
 * 两边的唯一共同真相是 {@link OrderStateMachine} 的边表。
 *
 * <p><b>阻断原因口径</b>：只写能确定性判定的条件。缺的条件宁可不写——执行时会由后端拒绝，
 * 但绝不写"可能不行"这种模糊提示来吓用户。
 */
public final class OrderCapabilityPlanner {

    private OrderCapabilityPlanner() {
    }

    /**
     * 判定所需事实（由 `OrderService#detail` 从已加载的聚合里填）。
     *
     * <p>字段全部是"已经查到的结论"，不是查询条件：本类不做任何 IO。
     */
    public static final class Facts {
        /** 当前状态（决定边表）。 */
        public OrderStatus status = OrderStatus.RECEIVED;
        /** 报价状态码：0 无 / 1 草稿 / 2 已发送 / 3 已确认 / 4 已拒绝 / 5 已作废。 */
        public int quoteStatus;
        /** 是否存在当前生效诊断版本。 */
        public boolean hasDiagnosis;
        /** 当前诊断结论原文（NFF 判定用）。 */
        public String diagnosisResult;
        /** `repair_order.nff`。 */
        public int nff;
        /** 当前诊断的 `qc_required`（可为 null = 未填）。 */
        public Integer qcRequired;
        /** 最近一轮质检 id；无轮次为 null。 */
        public Long latestQcCheckId;
        /** 最近一轮质检结论：1 通过 / 2 不通过 / 0 待定 / null 无轮次。 */
        public Integer latestQcResult;
        /** 最近一轮是否存在不合格项。 */
        public boolean latestQcHasFailedItem;
        /** 最近一轮是否存在待判定项。 */
        public boolean latestQcHasPendingItem;
        /** 是否存在未结配件预留。 */
        public boolean hasOutstandingReservation;
        /** 是否已消耗过配件（回退需二次确认）。 */
        public boolean hasConsumedPart;
        /** 当前诊断版本绑定的故障证据数。 */
        public int evidenceCount;
        /** 是否存在已通过的 NFF 审批。 */
        public boolean hasNffApproval;
        /** 保修结论是否仍为待裁决。 */
        public boolean warrantyPending;
        /** 设备是否有序列号。 */
        public boolean hasDeviceSn;
        /** 应收（服务端派生）；null 表示无法计算。 */
        public BigDecimal receivable;
        /** 实收。 */
        public BigDecimal paid;
        /** 是否已有交付签名件。 */
        public boolean hasSignature;
    }

    /**
     * 生成计划。
     *
     * @param facts 事实快照（非 null）
     * @param perms 当前用户权限码集合（非 null；空集表示只有登录态）
     * @return 计划
     */
    public static OrderCapabilityVO plan(Facts facts, Set<String> perms) {
        Facts f = facts == null ? new Facts() : facts;
        Set<String> safePerms = perms == null ? Set.of() : perms;
        OrderStatus status = f.status == null ? OrderStatus.RECEIVED : f.status;

        List<ActionCapabilityVO> actions = new ArrayList<>();
        for (OrderAction action : OrderStateMachine.allowedActions(status)) {
            actions.add(build(action, status, f, safePerms));
        }
        String primary = actions.stream()
                .filter(item -> item.enabled && "PRIMARY".equals(item.prominence))
                .map(item -> item.code)
                .findFirst()
                .orElse(null);
        // 主操作不可用时退而求其次：让页面上至少有一个"可点的下一步"，而不是一片灰按钮
        if (primary == null) {
            primary = actions.stream()
                    .filter(item -> item.enabled && !"EXCEPTION".equals(item.prominence))
                    .map(item -> item.code)
                    .findFirst()
                    .orElse(null);
        }
        return new OrderCapabilityVO(stageLabel(status), stageHint(status, f), primary, actions);
    }

    // ------------------------------------------------------------------ 单动作

    private static ActionCapabilityVO build(OrderAction action, OrderStatus status, Facts f, Set<String> perms) {
        ActionCapabilityVO vo = new ActionCapabilityVO();
        vo.code = action.getCode();
        vo.label = label(action, status);
        vo.permission = action.getPermissionCode();
        vo.allowed = true;
        vo.permitted = perms.contains(action.getPermissionCode());
        vo.requireReason = action.isReasonRequired();
        vo.prominence = prominence(action);
        vo.blockers = blockers(action, status, f);
        vo.enabled = vo.allowed && vo.permitted && vo.blockers.isEmpty();
        vo.successHint = successHint(action, status);
        vo.riskHint = riskHint(action, status, f);
        vo.roleHint = roleHint(action);
        return vo;
    }

    /** 用户可读动作名；`ROLLBACK_STEP` 是"一码五边"，名字必须跟着来源状态走。 */
    private static String label(OrderAction action, OrderStatus status) {
        return switch (action) {
            case START_DIAGNOSIS -> "开始检测";
            case SUBMIT_DIAGNOSIS -> "提交诊断";
            case CONFIRM_QUOTE -> "确认报价并开工";
            case COMPLETE_REPAIR -> "完成维修";
            case PASS_QC -> "质检通过";
            case DELIVER -> "交付签收";
            case QC_RETURN -> "退回维修";
            case REQUEST_MORE_DIAGNOSIS -> "要求补充诊断";
            case ROLLBACK_STEP -> switch (status) {
                case DIAGNOSING -> "退回受理";
                case PENDING_APPROVAL -> "退回重新检测";
                case REPAIRING -> "退回报价确认";
                case QC_PENDING -> "退回维修中";
                case READY -> "退回质检";
                default -> "退回上一阶段";
            };
            case NFF_CLOSE -> "按未发现故障结案";
            case REFUSE_REPAIR -> "客户拒绝维修";
            case CANCEL_EARLY -> "撤销工单";
            case CANCEL_DIAGNOSING -> "撤销工单";
        };
    }

    private static String prominence(OrderAction action) {
        return switch (action) {
            case START_DIAGNOSIS, SUBMIT_DIAGNOSIS, CONFIRM_QUOTE, COMPLETE_REPAIR, PASS_QC, DELIVER -> "PRIMARY";
            case QC_RETURN, REQUEST_MORE_DIAGNOSIS -> "SECONDARY";
            case ROLLBACK_STEP, NFF_CLOSE, REFUSE_REPAIR, CANCEL_EARLY, CANCEL_DIAGNOSING -> "EXCEPTION";
        };
    }

    // ------------------------------------------------------------------ 前置条件

    private static List<String> blockers(OrderAction action, OrderStatus status, Facts f) {
        List<String> out = new ArrayList<>();
        switch (action) {
            case START_DIAGNOSIS -> {
                if (!f.hasDeviceSn) {
                    out.add("设备缺少序列号，请先补全设备档案");
                }
            }
            case SUBMIT_DIAGNOSIS -> {
                if (!f.hasDiagnosis) {
                    out.add("还没有保存诊断结论");
                }
                if (f.warrantyPending) {
                    out.add("保修结论待裁决，需先完成保修评估");
                }
            }
            case CONFIRM_QUOTE -> {
                if (f.warrantyPending) {
                    out.add("保修结论待裁决，不能开工");
                }
                if (f.quoteStatus != 2) {
                    out.add("没有已发送给客户的报价");
                }
            }
            case COMPLETE_REPAIR -> {
                if (f.hasOutstandingReservation) {
                    out.add("还有未结的配件预留，请先消耗或退回");
                }
            }
            case PASS_QC -> {
                if (f.latestQcCheckId == null) {
                    out.add("还没有提交质检记录");
                } else if (f.latestQcResult == null || f.latestQcResult != 1) {
                    out.add("最近一轮质检尚未判定通过");
                }
                if (f.latestQcHasPendingItem) {
                    out.add("存在待判定的质检项");
                }
            }
            case DELIVER -> {
                if (!f.hasSignature) {
                    out.add("还没有上传客户签收凭证");
                }
                if (f.receivable != null && f.paid != null && f.paid.compareTo(f.receivable) < 0) {
                    out.add("实收金额小于应收");
                }
            }
            case QC_RETURN -> {
                if (f.latestQcCheckId == null) {
                    out.add("还没有提交质检记录");
                } else if (!f.latestQcHasFailedItem) {
                    out.add("最近一轮没有不合格项，无需退回");
                }
            }
            case REQUEST_MORE_DIAGNOSIS -> {
                if (f.quoteStatus == 3) {
                    out.add("报价已确认，不能要求补充诊断");
                }
            }
            case NFF_CLOSE -> {
                if (!isNffDiagnosis(f)) {
                    out.add("当前诊断结论不是「未发现故障」");
                }
                if (f.evidenceCount <= 0) {
                    out.add("缺少故障证据照片");
                }
                if (f.qcRequired != null && f.qcRequired != 0) {
                    out.add("当前诊断要求质检，不能按未发现故障结案");
                }
                if (f.hasOutstandingReservation || f.hasConsumedPart) {
                    out.add("本单已使用配件，不能按未发现故障结案");
                }
                if (!f.hasNffApproval) {
                    out.add("缺少主管审批");
                }
            }
            case REFUSE_REPAIR -> {
                if (f.quoteStatus == 3) {
                    out.add("报价已确认，请改用回退或撤单");
                }
            }
            case ROLLBACK_STEP -> {
                // 回退没有硬前置，但需要人确认；风险在 riskHint 里说清楚
            }
            default -> {
            }
        }
        return List.copyOf(out);
    }

    private static String successHint(OrderAction action, OrderStatus status) {
        return switch (action) {
            case START_DIAGNOSIS -> "工单已进入检测，可在下方录入检测项目。";
            case SUBMIT_DIAGNOSIS -> "诊断已提交，下一步生成报价并等待客户确认。";
            case CONFIRM_QUOTE -> "客户已确认，工单进入维修执行。";
            case COMPLETE_REPAIR -> "维修已提交，等待质检。";
            case PASS_QC -> "质检已通过，可以准备交付。";
            case DELIVER -> "已交付，质保凭证同步生成。";
            case QC_RETURN -> "已退回维修，本轮质检记录保留。";
            case REQUEST_MORE_DIAGNOSIS -> "已退回检测，原报价版本作废。";
            case ROLLBACK_STEP -> "已退回上一阶段，相关草稿同步作废。";
            case NFF_CLOSE -> "已按未发现故障结案，等待交付。";
            case REFUSE_REPAIR -> "工单已关闭，检测费已记录。";
            case CANCEL_EARLY, CANCEL_DIAGNOSING -> "工单已取消。";
        };
    }

    private static String riskHint(OrderAction action, OrderStatus status, Facts f) {
        return switch (action) {
            case ROLLBACK_STEP -> switch (status) {
                case PENDING_APPROVAL -> "退回会作废当前草稿报价并释放配件预留。";
                case REPAIRING -> f.hasConsumedPart
                        ? "退回会作废已确认报价并释放预留；本单已消耗配件，需要二次确认。"
                        : "退回会作废已确认报价并释放配件预留。";
                case READY -> "退回会作废当前报告草稿。";
                default -> "退回会保留历史记录，但需要重新走后续环节。";
            };
            case REFUSE_REPAIR -> "结案后不可恢复，将按规则写入检测费。";
            case CANCEL_EARLY, CANCEL_DIAGNOSING -> "取消后不可恢复。";
            case NFF_CLOSE -> "结案会作废未确认报价并释放预留，之后直接进入交付。";
            default -> null;
        };
    }

    private static String roleHint(OrderAction action) {
        return switch (action) {
            case START_DIAGNOSIS, SUBMIT_DIAGNOSIS -> "技师";
            case CONFIRM_QUOTE -> "客服 / 门店";
            case COMPLETE_REPAIR -> "技师";
            case PASS_QC, QC_RETURN -> "质检";
            case DELIVER -> "客服 / 门店";
            case NFF_CLOSE -> "技师提交，主管审批";
            default -> null;
        };
    }

    private static boolean isNffDiagnosis(Facts f) {
        if (f.nff == 1) {
            return true;
        }
        String result = f.diagnosisResult == null ? "" : f.diagnosisResult.trim().toUpperCase(java.util.Locale.ROOT);
        return result.contains("NFF") || result.contains("未发现故障") || result.contains("未复现");
    }

    // ------------------------------------------------------------------ 阶段文案

    private static String stageLabel(OrderStatus status) {
        return switch (status) {
            case RECEIVED -> "受理";
            case DIAGNOSING -> "检测";
            case PENDING_APPROVAL -> "报价确认";
            case REPAIRING -> "维修";
            case QC_PENDING -> "质检";
            case READY -> "待交付";
            case DELIVERED -> "已交付";
            case CANCELLED -> "已取消";
        };
    }

    private static String stageHint(OrderStatus status, Facts f) {
        return switch (status) {
            case RECEIVED -> "设备已收件，等待技师开始检测。";
            case DIAGNOSING -> f.hasDiagnosis
                    ? "检测结论已保存，可提交进入报价。"
                    : "录入检测项目与故障结论，完成后提交诊断。";
            case PENDING_APPROVAL -> {
                if (f.quoteStatus == 2) {
                    yield "报价已发送，等待客户确认。";
                }
                if (f.quoteStatus == 4) {
                    yield "客户已拒绝报价，请确认后续处理方式。";
                }
                yield "诊断已提交，生成报价后发送给客户确认。";
            }
            case REPAIRING -> "客户已确认，按维修方案执行并登记配件使用。";
            case QC_PENDING -> "维修已完成，等待质检判定。";
            case READY -> "质检已通过，完成签收与收款后交付。";
            case DELIVERED -> "已交付，可查询质保与历史维修记录。";
            case CANCELLED -> "工单已取消，不可再推进。";
        };
    }

}
