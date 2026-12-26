package com.fangxuele.wepush.next.provider.standard;

import java.net.URI;

public final class TencentSmsProviderFactory extends CloudMessageProviderFactory {
    public TencentSmsProviderFactory() { super(Vendor.TENCENT, null); }
    TencentSmsProviderFactory(URI testEndpoint) { super(Vendor.TENCENT, testEndpoint); }
}
