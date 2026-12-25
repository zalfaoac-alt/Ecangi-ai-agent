package org.ecangi.agent.iaaa.deepmemory
import java.io.File
object DeviceKey{fun init(c:android.content.Context){}}
object SecureJson{class Damaged:Exception();fun decode(b:ByteArray)=b.toString(Charsets.UTF_8);fun text(f:File)=if(f.isFile)f.readText() else null;fun read(f:File,b:(String)->Unit){text(f)?.let(b)};fun write(f:File,s:String){f.writeText(s)}}
