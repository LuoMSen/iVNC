/* Bounded, in-memory diagnostic history. Inputs must be protocol metadata, never login or payload data. */
package dev.ivnc.nativeclient;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Set;

/** Retains connection stages for explicit user copying without writing logs to disk. */
final class DebugLog {
    private static final int MAX_ENTRIES=256;
    private static final int MAX_MESSAGE=1024;
    private static final Set<String> KINDS=Set.of("status","error","size","frames","protocol","public-key","metrics");
    private final ArrayDeque<String> entries=new ArrayDeque<>();
    private final String header;
    private android.content.SharedPreferences history;
    private static final int HISTORY_LIMIT=16384;
    void attach(android.content.Context context){history=context.getSharedPreferences("maclink-stability",0);}
    private void persistFailure(String kind,String message){
        if(history==null)return;
        // Persist only fixed diagnostic categories and numeric counters, never arbitrary native text.
        String category=message.startsWith("HP media recovery:")?"media recovery":message.startsWith("HP decoder recovery:")?"decoder recovery":message.startsWith("High Performance receive")?"UDP receive":message.startsWith("High Performance negotiation")?"negotiation":message.startsWith("High Performance recovery")?"recovery limit":message.startsWith("Activity stopped")?"activity stopped":message.startsWith("Texture surface destroyed")?"surface destroyed":message.startsWith("Reconnecting in ")?"reconnect scheduled":kind.equals("error")?"connection error":null;
        if(category==null)return;
        String counters="";if(category.equals("media recovery")||category.equals("decoder recovery")){java.util.regex.Matcher m=java.util.regex.Pattern.compile("[a-z_]+=[0-9]+").matcher(message);while(m.find())counters+=" "+m.group();}
        String value=history.getString("events","")+System.currentTimeMillis()+" "+category+counters+"\\n";
        if(value.length()>HISTORY_LIMIT){int cut=value.indexOf('\\n',value.length()-HISTORY_LIMIT);value=cut<0?"":value.substring(cut+1);}
        history.edit().putString("events",value).apply();
    }
    private final long start=System.nanoTime();
    DebugLog(String metadata){header=metadata+"\nLog contains protocol metadata only; no login details, addresses, keys or screen contents.\n";}
    synchronized void add(String kind,String message){
        if(!KINDS.contains(kind)||message==null)return;
        persistFailure(kind,message);
        String bounded=message.length()>MAX_MESSAGE?message.substring(0,MAX_MESSAGE)+"…":message;
        entries.addLast(String.format(Locale.ROOT,"%8.3fs [%s] %s",(System.nanoTime()-start)/1e9,kind,bounded.trim()));
        while(entries.size()>MAX_ENTRIES)entries.removeFirst();
    }
    synchronized String snapshot(){return header+"\n"+String.join("\n",entries)+(history==null?"":"\n\nLocal stability history (epoch ms)\n"+history.getString("events",""));}
    synchronized void clear(){entries.clear();if(history!=null)history.edit().remove("events").apply();}
}
