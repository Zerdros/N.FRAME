package studio.rinnco.frame;

import java.util.concurrent.*;

// Resource ownership stays with the finalizer even if a vendor codec stalls.
final class CodecStop {
    static boolean finish(Callable<Boolean> action,long timeoutMs) throws TimeoutException {
        FutureTask<Boolean> done=new FutureTask<>(action);
        Thread thread=new Thread(done,"Codec finalizer");
        thread.setDaemon(true);
        thread.start();
        try{return done.get(timeoutMs,TimeUnit.MILLISECONDS);}
        catch(InterruptedException e){Thread.currentThread().interrupt();return false;}
        catch(ExecutionException e){return false;}
    }
}
