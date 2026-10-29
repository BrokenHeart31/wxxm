package com.wxxm.domain.order;

import java.util.Set;

/**
 * 一条合法边：`(action, from) → to` + 同事务副作用（`docs/design/11-p2-core-loop-arch.md` §2.2）。
 *
 * <p>`eventType` **刻意不放在这里**：它是 `action` 的单值函数（§2.3），放在边上会产生"同码两条边
 * 给出不同 event_type"的可能，属于第二真相源。{@link OrderStateMachine#eventTypeOf} 才是查法。
 *
 * @param action     动作码
 * @param from       起点状态（由服务端按当前状态唯一确定，客户端不得传）
 * @param to         终点状态
 * @param sideEffects 同事务副作用集合（不可变）
 */
public record Transition(OrderAction action, OrderStatus from, OrderStatus to, Set<SideEffect> sideEffects) {

    /** 归一化：sideEffects 永不为 null。 */
    public Transition {
        sideEffects = sideEffects == null ? Set.of() : Set.copyOf(sideEffects);
    }

    /**
     * 该边是否声明了某个副作用。
     *
     * @param effect 副作用
     * @return 是否声明
     */
    public boolean has(SideEffect effect) {
        return effect != null && sideEffects.contains(effect);
    }
}
