package com.fangxuele.tool.push.logic.msgthread;

import cn.hutool.json.JSONUtil;
import com.fangxuele.tool.push.logic.InfinityTaskRunThread;
import com.fangxuele.tool.push.logic.msgsender.IMsgSender;
import com.fangxuele.tool.push.logic.msgsender.SendResult;
import com.fangxuele.tool.push.util.ConsoleUtil;
import org.apache.commons.lang3.exception.ExceptionUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * <pre>
 * 消息异步发送服务线程
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2019/7/7.
 */
public class MsgInfinitySendThread extends Thread {

    private IMsgSender iMsgSender;

    private InfinityTaskRunThread infinityTaskRunThread;

    private final String workerName;

    public MsgInfinitySendThread(IMsgSender msgSender, InfinityTaskRunThread infinityTaskRunThread, String workerName) {
        super(workerName);
        this.workerName = workerName;
        this.iMsgSender = msgSender;
        this.infinityTaskRunThread = infinityTaskRunThread;
        infinityTaskRunThread.inFlightWorkers.incrementAndGet();
        infinityTaskRunThread.activeThreadConcurrentLinkedQueue.offer(workerName);
        infinityTaskRunThread.threadStatusMap.put(workerName, true);
    }

    @Override
    public void run() {
        if (!com.fangxuele.tool.push.update.ClassicUpdateGuard.startTask()) {
            infinityTaskRunThread.activeThreadConcurrentLinkedQueue.remove(workerName);
            infinityTaskRunThread.threadStatusMap.put(workerName, false);
            infinityTaskRunThread.returnSender(iMsgSender);
            infinityTaskRunThread.inFlightWorkers.decrementAndGet();
            return;
        }
        try {
            int batchSize = Math.max(1, iMsgSender.recommendedBatchSize());
            while (infinityTaskRunThread.running
                    && Boolean.TRUE.equals(infinityTaskRunThread.threadStatusMap.get(workerName))
                    && !infinityTaskRunThread.toSendConcurrentLinkedQueue.isEmpty()) {
                List<String[]> batch = new ArrayList<>(batchSize);
                for (int i = 0; i < batchSize; i++) {
                    String[] msgData = infinityTaskRunThread.toSendConcurrentLinkedQueue.poll();
                    if (msgData == null) {
                        break;
                    }
                    batch.add(msgData);
                }
                if (batch.isEmpty()) {
                    continue;
                }
                try {
                    List<SendResult> results = iMsgSender.sendBatch(batch);
                    if (results == null || results.size() != batch.size() || results.stream().anyMatch(java.util.Objects::isNull)) {
                        throw new IllegalStateException("批量发送返回结果数量不一致：请求=" + batch.size() + "，结果=" + results.size());
                    }
                    for (int i = 0; i < batch.size(); i++) {
                        recordResult(batch.get(i), results.get(i));
                    }
                } catch (Exception e) {
                    ConsoleUtil.pushLog(infinityTaskRunThread.getLogWriter(), "批次发送结果待核对，不自动补发");
                    for (String[] msgData : batch) {
                        infinityTaskRunThread.unknownRecords.increment();
                        infinityTaskRunThread.sendUnknownList.add(msgData);
                        infinityTaskRunThread.increaseProcessed();
                    }
                }
            }
        } finally {
            infinityTaskRunThread.activeThreadConcurrentLinkedQueue.remove(workerName);
            infinityTaskRunThread.threadStatusMap.put(workerName, false);
            infinityTaskRunThread.returnSender(iMsgSender);
            infinityTaskRunThread.inFlightWorkers.decrementAndGet();
            com.fangxuele.tool.push.update.ClassicUpdateGuard.finishTask();
        }
    }

    private void recordResult(String[] msgData, SendResult sendResult) {
        if(infinityTaskRunThread.getTTask().getMsgType()==com.fangxuele.tool.push.logic.MessageTypeEnum.HTTP_CODE&&java.util.Objects.equals(infinityTaskRunThread.getTTask().getSaveResult(),1)){
            String body=sendResult instanceof com.fangxuele.tool.push.logic.msgsender.HttpSendResult http ? http.getBody() : "";
            msgData=org.bouncycastle.util.Arrays.append(msgData,body==null?"":body);
        }
        if (sendResult.isSuccess()) {
            infinityTaskRunThread.increaseSuccess();
            infinityTaskRunThread.sendSuccessList.add(msgData);
        } else if (sendResult.isSafeToRetry()) {
            infinityTaskRunThread.increaseFail();
            infinityTaskRunThread.sendFailList.add(msgData);
            ConsoleUtil.pushLog(infinityTaskRunThread.getLogWriter(), "发送明确失败（可核对后手动重试）");
        } else {
            infinityTaskRunThread.unknownRecords.increment(); infinityTaskRunThread.sendUnknownList.add(msgData);
        }
        infinityTaskRunThread.increaseProcessed();
    }
}
