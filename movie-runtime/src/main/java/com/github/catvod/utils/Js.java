package com.github.catvod.utils;

import com.quickjs.JSContext;
import com.quickjs.QuickJS;

public final class Js implements AutoCloseable {
    public String eval(String source) throws Exception { return eval(source, "{}"); }
    public String eval(String source, String options) throws Exception {
        QuickJS runtime = QuickJS.createRuntime();
        JSContext context = runtime.createContext();
        try {
            Object result = context.executeScript(source, "tvbox-spider-js.js");
            return result == null ? "" : String.valueOf(result);
        } finally {
            context.close();
            runtime.close();
        }
    }
    @Override public void close() { }
}
