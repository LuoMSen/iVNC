package dev.ivnc.nativeclient;

import java.util.ArrayDeque;

/** FIFO of assembled HEVC pictures. Overflow must trigger session recovery. */
final class HpDecodeQueue {
    record Task(long epoch, HpVideo.Picture picture, long queuedNs) {}
    private final ArrayDeque<Task> tasks = new ArrayDeque<>();
    private final int maxTasks, maxBytes;
    private int bytes;
    HpDecodeQueue(int maxTasks,int maxBytes) {
        if(maxTasks<1||maxBytes<1)throw new IllegalArgumentException("decode queue capacity");
        this.maxTasks=maxTasks;this.maxBytes=maxBytes;
    }
    synchronized boolean offer(long epoch,HpVideo.Picture picture) {
        int size=picture.data().length;
        if(tasks.size()>=maxTasks||size>maxBytes-bytes)return false;
        tasks.addLast(new Task(epoch,picture,System.nanoTime()));
        bytes+=size;notifyAll();return true;
    }
    synchronized Task poll() {
        Task task=tasks.pollFirst();
        if(task!=null)bytes-=task.picture().data().length;
        return task;
    }
    synchronized Task await(long millis)throws InterruptedException {
        if(tasks.isEmpty())wait(millis);
        return poll();
    }
    synchronized void clear(){tasks.clear();bytes=0;notifyAll();}
    synchronized int size(){return tasks.size();}
    synchronized int bytes(){return bytes;}
    synchronized long oldestMs(){
        Task task=tasks.peekFirst();
        return task==null?0:Math.max(0,(System.nanoTime()-task.queuedNs())/1000000);
    }
}
