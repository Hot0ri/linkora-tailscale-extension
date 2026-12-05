package top.linkora.module.contract;

/** Preview extension boundary. The Linkora host brokers provider interactions. */
interface ILinkoraExtension {
    int protocolVersion();
    String descriptor();
    String createRuntimeRequest(String request);
    String acceptRuntimeResult(String result);
}

