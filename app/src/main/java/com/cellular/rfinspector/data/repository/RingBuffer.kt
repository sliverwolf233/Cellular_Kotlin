package com.cellular.rfinspector.data.repository

/**
 * 固定容量内存环形队列：图表历史数据的载体。
 *
 * 为什么手写而不用 ArrayDeque？
 *  1. 语义即需求：固定容量、O(1) 追加、满后自动覆盖最旧样本；
 *  2. ArrayDeque.removeFirst() + addLast() 是两次操作，并发窗口内快照可能交错；
 *  3. 内部数组只分配一次 —— 2Hz 的采样频率下零 GC 压力（极致性能考虑）。
 *
 * 线程模型：方法级 @Synchronized。写线程（flow 采集协程）与读线程（UI 快照请求）
 * 各只有一个，锁竞争趋近于零，这里选择最简单正确的实现。
 */
class RingBuffer<T : Any>(private val capacity: Int) {

    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val items = arrayOfNulls<Any?>(capacity)
    private var writeIndex = 0   // 下一次写入的位置
    private var size = 0

    /** 追加一个元素；队列已满时覆盖最旧元素（滑动窗口语义） */
    @Synchronized
    fun add(item: T) {
        items[writeIndex] = item
        writeIndex = (writeIndex + 1) % capacity
        if (size < capacity) size++
    }

    /** 当前有效样本数 */
    @Synchronized
    fun count(): Int = size

    /** 时间序快照（最旧 → 最新）。O(n) 分配一个 ArrayList，2Hz 下可忽略 */
    @Synchronized
    @Suppress("UNCHECKED_CAST")
    fun snapshot(): List<T> {
        if (size == 0) return emptyList()
        val start = (writeIndex - size + capacity) % capacity
        return List(size) { i -> items[(start + i) % capacity] as T }
    }

    @Synchronized
    fun clear() {
        items.fill(null)
        writeIndex = 0
        size = 0
    }
}
