package cumulo.core.order

/**
 * 待办拖动排序的纯逻辑。
 *
 * 不持有状态、不碰数据库：界面只负责告诉它“从哪拖到哪”，
 * 它返回新的 id 顺序，再由 `ItemsRepository.setTodoOrder` 一次事务落库。
 */
object TodoOrder {

    /**
     * 把 [from] 移到 [to] 之后/之前的位置，返回新列表。
     *
     * `to` 是**目标索引**（移动完成后该条所在的位置），越界自动夹取；
     * 输入列表不被修改。空列表或单元素列表原样返回。
     */
    fun move(ids: List<String>, from: Int, to: Int): List<String> {
        if (ids.size < 2) return ids
        if (from !in ids.indices) return ids
        val target = to.coerceIn(0, ids.lastIndex)
        if (target == from) return ids
        val out = ids.toMutableList()
        val moved = out.removeAt(from)
        out.add(target, moved)
        return out
    }
}
