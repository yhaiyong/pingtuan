package cn.bugstack.infrastructure.executor;

import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.Field;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 容量可动态调整的阻塞队列
 * <p>
 * LinkedBlockingQueue 的 capacity 是 final 字段，这里通过反射修改，
 * 并唤醒阻塞在 notFull 条件上的生产者（否则扩容后已阻塞的线程不会立刻感知）。
 * <p>
 * 说明：JDK 8 下对实例 final 字段 setAccessible(true) 后可直接赋值。
 * 若运行环境禁止反射（如被 SecurityManager 管控），setCapacity 会失败并返回 false，
 * 此时线程池仍可正常调整 core/max，只是队列容量保持原值 —— 属于可降级设计。
 */
@Slf4j
public class ResizableCapacityLinkedBlockingQueue<E> extends LinkedBlockingQueue<E> {

    private static final long serialVersionUID = 1L;

    public ResizableCapacityLinkedBlockingQueue(int capacity) {
        super(capacity);
    }

    /**
     * @return true 调整成功
     */
    public boolean setCapacity(int capacity) {
        if (capacity <= 0) {
            return false;
        }
        if (capacity == remainingCapacity() + size()) {
            return true;
        }
        try {
            Field capacityField = LinkedBlockingQueue.class.getDeclaredField("capacity");
            capacityField.setAccessible(true);
            capacityField.setInt(this, capacity);

            // 扩容后唤醒阻塞的生产者
            Field putLockField = LinkedBlockingQueue.class.getDeclaredField("putLock");
            putLockField.setAccessible(true);
            ReentrantLock putLock = (ReentrantLock) putLockField.get(this);
            Field notFullField = LinkedBlockingQueue.class.getDeclaredField("notFull");
            notFullField.setAccessible(true);
            Condition notFull = (Condition) notFullField.get(this);
            putLock.lock();
            try {
                notFull.signalAll();
            } finally {
                putLock.unlock();
            }
            return true;
        } catch (Exception e) {
            log.warn("调整队列容量失败，队列容量保持不变 capacity:{}", capacity, e);
            return false;
        }
    }

}
