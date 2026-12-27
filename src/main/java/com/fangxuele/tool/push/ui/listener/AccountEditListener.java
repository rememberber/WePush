package com.fangxuele.tool.push.ui.listener;

import cn.hutool.log.Log;
import cn.hutool.log.LogFactory;
import com.fangxuele.tool.push.ui.form.*;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.TAccountMapper;
import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.PreviewSendPlan;
import com.fangxuele.tool.push.ui.form.account.AccountFormFactory;
import org.apache.commons.lang3.StringUtils;

import javax.swing.*;

/**
 * <pre>
 * 编辑账号tab相关事件监听
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2021/3/19.
 */
public class AccountEditListener {
    private static final Log logger = LogFactory.get();
    private static final TAccountMapper accounts = MybatisUtil.getSqlSession().getMapper(TAccountMapper.class);

    public static void addListeners() {
        AccountEditForm accountEditForm = AccountEditForm.getInstance();

        // 保存按钮事件
        accountEditForm.getAccountSaveButton().addActionListener(e -> {
            String accountName = accountEditForm.getAccountNameField().getText().strip();
            if (StringUtils.isBlank(accountName)) {
                JOptionPane.showMessageDialog(MainWindow.getInstance().getMainPanel(), "请填写账号名称！\n\n", "失败",
                        JOptionPane.ERROR_MESSAGE);
                return;
            }

            try {
                int type = App.config.getMsgType();
                TAccount before = accounts.selectByMsgTypeAndAccountName(type, accountName);
                AccountFormFactory.getAccountForm().save(accountName);
                TAccount after = accounts.selectByMsgTypeAndAccountName(type, accountName);
                if (after != null && (before == null || !PreviewSendPlan.sameAccount(before, after))) {
                    AccountEditForm.init(accountName);
                    AccountManageForm.getInstance().getListSupport().resetSearch();
                    AccountManageForm.initMessageList(after.getId());
                    MessageManageForm.initForAccount(accountName);
                    PeopleManageForm.init();
                }
            } catch (Exception e1) {
                JOptionPane.showMessageDialog(MainWindow.getInstance().getMainPanel(), "保存失败，请检查必填字段及账号配置。", "失败",
                        JOptionPane.ERROR_MESSAGE);
                logger.error("account save failed: {}", e1.getClass().getSimpleName());
            }

        });

    }
}