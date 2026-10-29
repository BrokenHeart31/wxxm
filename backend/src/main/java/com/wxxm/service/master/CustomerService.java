package com.wxxm.service.master;

import com.wxxm.common.PageQuery;
import com.wxxm.common.PhoneMasker;
import com.wxxm.common.TimeFormats;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.entity.Customer;
import com.wxxm.mapper.CustomerMapper;
import com.wxxm.vo.CustomerListItem;
import com.wxxm.vo.PageResult;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 客户主数据（`T-P201`）：一档一客户 + 手机号活跃唯一（`uk_customer_phone(phone, active_flag)`）。
 *
 * <p>**禁止静默改名或建重复客户**（`endpoints-order.md §1 ⑤`）：
 * 手机号命中活跃客户时，`name` 相同 → 复用；`name` 不同 → `400 + data.reason="CUSTOMER_CONFLICT"`，
 * 提示调用方改用 `customerId`。这条规则的意义是把"两个人共用一个手机号"这类脏数据挡在入口，
 * 而不是让系统在背后悄悄改掉客户姓名。
 */
@Service
public class CustomerService {

    /** 契约手机号格式（`endpoints-order.md §1 ⑤`）。 */
    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");

    /** `data.reason` 枚举值：手机号命中但姓名不同。 */
    public static final String REASON_CUSTOMER_CONFLICT = "CUSTOMER_CONFLICT";

    /** `keyword` 长度上限（`§10 ④`）。 */
    private static final int MAX_KEYWORD_LENGTH = 64;
    /** `phone` 长度上限（`§10 ④`）。 */
    private static final int MAX_PHONE_LENGTH = 20;

    private final CustomerMapper customerMapper;

    public CustomerService(CustomerMapper customerMapper) {
        this.customerMapper = customerMapper;
    }

    /**
     * 按手机号解析或新建客户。
     *
     * @param name  姓名（`customer{}` 路径必填，≤64）
     * @param phone 手机号（必须匹配 `^1[3-9]\d{9}$`）
     * @param type  1 个人 / 2 企业（null 按 1）
     * @return 已存在的同一客户，或新建的客户（`id` 已回填）
     * @throws BadRequestException 手机号非法 / 姓名与库内不一致（`data.reason=CUSTOMER_CONFLICT`）
     */
    public Customer resolveOrCreate(String name, String phone, Integer type) {
        String normalizedName = requireText(name, "customer.name", 64);
        String normalizedPhone = requireText(phone, "customer.phone", MAX_PHONE_LENGTH);
        if (!PHONE_PATTERN.matcher(normalizedPhone).matches()) {
            throw new BadRequestException("customer.phone 不是合法的中国大陆手机号");
        }
        if (type != null && type != 1 && type != 2) {
            throw new BadRequestException("customer.type 只能是 1（个人）或 2（企业）");
        }
        Customer existing = customerMapper.findActiveByPhone(normalizedPhone);
        if (existing != null) {
            return reuseOrConflict(existing, normalizedName);
        }
        Customer created = new Customer();
        created.name = normalizedName;
        created.phone = normalizedPhone;
        created.type = type == null ? 1 : type;
        created.createdBy = AuditActor.current();
        try {
            customerMapper.insert(created);
            return created;
        } catch (DataIntegrityViolationException duplicate) {
            // 并发建同号客户：uk_customer_phone 1062 → 事务内重查一次再决定复用
            Customer raced = customerMapper.findActiveByPhone(normalizedPhone);
            if (raced == null) {
                throw new BadRequestException("客户建档失败：手机号唯一键冲突后仍查不到记录，请重试");
            }
            return reuseOrConflict(raced, normalizedName);
        }
    }

    private static Customer reuseOrConflict(Customer existing, String requestedName) {
        String existingName = existing.name == null ? "" : existing.name.trim();
        if (existingName.equals(requestedName)) {
            return existing;
        }
        // 禁止静默改名 / 建重复：把"改用 customerId"这条出口显式交回客户端
        throw new BadRequestException(
                "该手机号已存在客户（id=" + existing.id + "），姓名与请求不一致，请改用 customerId",
                Map.of("reason", REASON_CUSTOMER_CONFLICT));
    }

    /**
     * 按 id 取**未删除**客户（建单 `customerId` 路径）。
     *
     * @param customerId 客户 id
     * @return 客户
     * @throws NotFoundException 不存在或已软删（`endpoints-order.md §1 ⑤` 要求 404）
     */
    public Customer requireActive(Long customerId) {
        if (customerId == null) {
            throw new BadRequestException("customerId 不能为空");
        }
        Customer customer = customerMapper.findEntityById(customerId);
        if (customer == null) {
            throw new NotFoundException("客户不存在");
        }
        return customer;
    }

    /**
     * 客户分页查询（`GET /api/customers`）。
     *
     * @param current  页码（≥1）
     * @param size     每页条数（1~100）
     * @param keyword  姓名模糊（可空，≤64）
     * @param phone    手机号精确（可空，≤20；用于建单前查重）
     * @return 分页结果（手机号已脱敏）
     */
    public PageResult<CustomerListItem> list(long current, long size, String keyword, String phone) {
        PageQuery page = PageQuery.of(current, size);
        String normalizedKeyword = trimToNull(keyword);
        if (normalizedKeyword != null && normalizedKeyword.length() > MAX_KEYWORD_LENGTH) {
            throw new BadRequestException("keyword 长度不得超过 " + MAX_KEYWORD_LENGTH);
        }
        String normalizedPhone = trimToNull(phone);
        if (normalizedPhone != null && normalizedPhone.length() > MAX_PHONE_LENGTH) {
            throw new BadRequestException("phone 长度不得超过 " + MAX_PHONE_LENGTH);
        }
        long total = customerMapper.countPage(normalizedKeyword, normalizedPhone);
        if (total == 0) {
            return PageResult.of(List.of(), 0L, current, size);
        }
        List<CustomerListItem> records = customerMapper
                .findPage(normalizedKeyword, normalizedPhone, page.offset(), (int) size)
                .stream()
                .map(row -> new CustomerListItem(row.id, row.name, PhoneMasker.mask(row.phone), row.type,
                        TimeFormats.iso(row.createdAt)))
                .toList();
        return PageResult.of(records, total, current, size);
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new BadRequestException(field + " 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BadRequestException(field + " 长度不得超过 " + maxLength);
        }
        return trimmed;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
