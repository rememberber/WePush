package com.fangxuele.wepush.next.provider.standard;

import java.net.URI;

public final class JsmsProviderFactory extends CloudMessageProviderFactory {
    public JsmsProviderFactory() { super(Vendor.JSMS, null); }
    JsmsProviderFactory(URI testEndpoint) { super(Vendor.JSMS, testEndpoint); }
}
