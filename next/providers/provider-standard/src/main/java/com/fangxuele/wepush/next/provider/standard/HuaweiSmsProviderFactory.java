package com.fangxuele.wepush.next.provider.standard;

import java.net.URI;

public final class HuaweiSmsProviderFactory extends CloudMessageProviderFactory {
    public HuaweiSmsProviderFactory() { super(Vendor.HUAWEI, null); }
    HuaweiSmsProviderFactory(URI testEndpoint) { super(Vendor.HUAWEI, testEndpoint); }
}
