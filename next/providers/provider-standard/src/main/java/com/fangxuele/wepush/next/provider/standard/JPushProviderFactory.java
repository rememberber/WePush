package com.fangxuele.wepush.next.provider.standard;

import java.net.URI;

public final class JPushProviderFactory extends CloudMessageProviderFactory {
    public JPushProviderFactory() { super(Vendor.JPUSH, null); }
    JPushProviderFactory(URI testEndpoint) { super(Vendor.JPUSH, testEndpoint); }
}
