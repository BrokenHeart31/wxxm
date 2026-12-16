package com.wxxm.service.part;

import com.wxxm.common.JsonBody;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.domain.device.DeviceKind;
import com.wxxm.entity.Part;
import com.wxxm.mapper.PartReceiptMapper;
import com.wxxm.mapper.PartStockMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderActionGuard;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class PartReceiptService {
    private static final Set<String> LINE = Set.of("code", "receiptNo", "qty");
    private static final Set<String> NEW_PART = Set.of("code", "receiptNo", "qty", "name", "unit",
            "refPrice", "category", "deviceKind", "compatibleBrand", "compatibleModel");
    private final PartReceiptMapper inbound;
    private final PartStockMapper stock;
    private final OrderActionGuard guard;

    public PartReceiptService(PartReceiptMapper inbound, PartStockMapper stock, OrderActionGuard guard) {
        this.inbound = inbound;
        this.stock = stock;
        this.guard = guard;
    }

    @Transactional
    public Object receive(String body, String key, AuthPrincipal actor) {
        if (!actor.isStaff() || actor.branchId() == null ||
                !(actor.roles().contains("WH") || actor.roles().contains("ADMIN"))) {
            throw new ForbiddenException("请由本网点仓管登记到货");
        }
        long branch = actor.branchId();
        var ticket = guard.begin("part:receipt", key, "POST", "/api/parts/receipts#" + branch, body, "part_stock");
        if (ticket.replay()) return ticket.replayData();
        var input = JsonBody.object(body);
        boolean create = JsonBody.has(input, "name");
        JsonBody.rejectUnknown(input, create ? NEW_PART : LINE, "入库明细");
        String code = required(input, "code", 64, "配件编码");
        String receipt = required(input, "receiptNo", 64, "入库单号").toUpperCase(Locale.ROOT);
        if (!receipt.matches("[A-Z0-9][A-Z0-9._/-]{0,63}")) {
            throw new BadRequestException("入库单号请使用字母、数字、点、横线、下划线或斜线");
        }
        BigDecimal qty = decimal(input, "qty", "入库数量");
        if (qty.signum() <= 0) throw new BadRequestException("入库数量必须大于零");
        String user = AuditActor.current();
        Part part = inbound.lockPart(code);
        if (create) {
            if (part != null) throw new ConflictException("该编码已存在，请在配件列表选择补货");
            add(input, code, user);
            part = inbound.lockPart(code);
        }
        if (part == null || !Integer.valueOf(1).equals(part.getStatus())) {
            throw new BadRequestException("配件不存在或已停用，请核对编码");
        }
        long id = part.getId();
        inbound.ensureStock(id, branch, user);
        var current = stock.findByPartAndBranchForUpdate(id, branch);
        var after = current.getQtyOnHand().add(qty);
        if (after.precision() > 12) throw new BadRequestException("入库后库存超出上限，请核对数量");
        String biz = "IN:" + branch + ":" + id + ":" + receipt;
        try {
            if (inbound.append(current.getId(), qty, receipt, biz, user) != 1 ||
                    inbound.increment(current.getId(), current.getVersion(), qty, user) != 1) {
                throw new ConflictException("库存已更新，请刷新核对");
            }
        } catch (DuplicateKeyException duplicate) {
            throw new ConflictException("本单已登记该配件，请核对单号和库存");
        }
        var result = Map.of("partId", id, "qtyOnHand", after.toPlainString(), "receiptNo", receipt);
        guard.succeed(ticket, result, "part_stock", current.getId());
        return result;
    }

    private void add(JsonNode input, String code, String user) {
        String brand = JsonBody.optionalStr(input, "compatibleBrand", 64);
        String model = JsonBody.optionalStr(input, "compatibleModel", 64);
        if ((brand == null) != (model == null)) throw new BadRequestException("请同时填写适配品牌与型号");
        BigDecimal price = decimal(input, "refPrice", "参考价");
        if (price.compareTo(new BigDecimal("999999.99")) > 0) throw new BadRequestException("参考价超出上限");
        inbound.addPart(code, required(input, "name", 128, "配件名称"), required(input, "unit", 16, "单位"),
                price, DeviceKind.parse(required(input, "deviceKind", 16, "设备类型")).name(),
                required(input, "category", 32, "配件子类"), brand, model, user);
    }

    private static BigDecimal decimal(JsonNode input, String key, String label) {
        String value = required(input, key, 13, label);
        if (!value.matches("[0-9]{1,10}([.][0-9]{1,2})?")) {
            throw new BadRequestException(label + "请填写非负数，最多两位小数");
        }
        return new BigDecimal(value).setScale(2);
    }

    private static String required(JsonNode input, String key, int max, String label) {
        String value = JsonBody.str(input, key);
        if (value == null || value.length() > max || value.chars().anyMatch(Character::isISOControl)) {
            throw new BadRequestException("请核对" + label + "，限 " + max + " 字");
        }
        return value;
    }
}
