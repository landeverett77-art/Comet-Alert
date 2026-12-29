package com.example.cometalert.scanner.protocol

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

data class SdsXmlNode(val name:String,val attributes:Map<String,String>,val children:List<SdsXmlNode>,val text:String?) {
    fun child(name:String)=children.firstOrNull{it.name.equals(name,true)}
    fun descendants(name:String):List<SdsXmlNode> = buildList { children.forEach { n -> if(n.name.equals(name,true)) add(n); addAll(n.descendants(name)) } }
    fun attribute(name:String)=attributes.entries.firstOrNull{it.key.equals(name,true)}?.value
}
data class SdsXmlDocument(val command:String,val root:SdsXmlNode,val rawXml:String)
class SdsXmlProtocolException(message:String,cause:Throwable?=null):Exception(message,cause)

/** One transport-neutral, bounded assembler for GSI/PSI/GLT/AST/MSI XML replies. */
class SdsXmlResponseAssembler(
    private val maxLines:Int=10_000, private val maxBytes:Int=4*1024*1024,
    private val maxElements:Int=10_000, private val maxDepth:Int=64, private val timeoutMs:Long=10_000
) {
    private val roots=mapOf("GSI" to "ScannerInfo","PSI" to "ScannerInfo","GLT" to "GLT","AST" to "AST","MSI" to "MSI")
    private var command:String?=null
    private val lines=ArrayList<String>()
    private var byteCount=0
    private var startedAt=0L
    @Synchronized fun reset(){command=null;lines.clear();byteCount=0;startedAt=0L}
    @Synchronized fun isAssembling():Boolean = command != null
    @Synchronized fun feed(line:String,nowMs:Long=System.currentTimeMillis()):SdsXmlDocument? {
        val header=roots.keys.firstOrNull{line.trim().equals("$it,<XML>",true)}
        if(header!=null){reset();command=header;startedAt=nowMs;return null}
        val active=command?:return null
        if(nowMs-startedAt>timeoutMs){reset();throw SdsXmlProtocolException("XML response expired.")}
        val size=line.toByteArray(Charsets.UTF_8).size
        if(lines.size+1>maxLines || byteCount+size+(if(lines.isEmpty())0 else 1)>maxBytes){reset();throw SdsXmlProtocolException("XML response exceeded framing limits.")}
        lines+=line;byteCount+=size+(if(lines.size==1)0 else 1)
        val xml=lines.joinToString("\n")
        val parsed=parse(active,xml)?:return null
        reset();return parsed
    }
    private fun parse(command:String,xml:String):SdsXmlDocument? {
        val p=Xml.newPullParser()
        try {
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,false)
            p.setFeature("http://xmlpull.org/v1/doc/features.html#process-docdecl",false)
            p.setInput(StringReader(xml))
            data class MutableNode(val name:String,val attrs:Map<String,String>,val children:MutableList<SdsXmlNode> = mutableListOf(),val text:StringBuilder=StringBuilder())
            val stack=ArrayDeque<MutableNode>();var root:SdsXmlNode?=null;var count=0;var event=p.eventType
            while(event!=XmlPullParser.END_DOCUMENT){
                when(event){
                    XmlPullParser.DOCDECL->throw SdsXmlProtocolException("DTD is not allowed.")
                    XmlPullParser.START_TAG->{
                        count++;if(count>maxElements||stack.size+1>maxDepth)throw SdsXmlProtocolException("XML structural limit exceeded.")
                        val attrs=buildMap{for(i in 0 until p.attributeCount)put(p.getAttributeName(i),p.getAttributeValue(i))}
                        stack.addLast(MutableNode(p.name,attrs))
                    }
                    XmlPullParser.TEXT,XmlPullParser.CDSECT->if(stack.isNotEmpty())stack.last().text.append(p.text)
                    XmlPullParser.END_TAG->{
                        val n=stack.removeLast();val built=SdsXmlNode(n.name,n.attrs,n.children.toList(),n.text.toString().trim().ifEmpty{null})
                        if(stack.isEmpty())root=built else stack.last().children.add(built)
                    }
                }
                event=p.next()
            }
            val node=root?:return null
            if(node.name!=roots[command])throw SdsXmlProtocolException("Unexpected $command XML root.")
            return SdsXmlDocument(command,node,xml)
        }catch(e:SdsXmlProtocolException){throw e}catch(e:Exception){
            val close="</"+roots[command]+">"
            if(xml.contains(close,true)||xml.trimEnd().endsWith("/>"))throw SdsXmlProtocolException("Malformed $command XML.",e)
            return null
        }
    }
}

/** Unknown tags/attributes are retained; optional values deliberately remain nullable. */
data class SdsScannerInfo(val properties:Map<String,String?>,val dynamicNodes:List<SdsXmlNode>) {
    companion object {
        fun from(document:SdsXmlDocument):SdsScannerInfo {
            val values=linkedMapOf<String,String?>()
            document.root.descendants("Property").forEach { n ->
                val name=n.attribute("Name")?:n.attribute("name")?:return@forEach
                values[name]=n.attribute("Value")?:n.attribute("value")?:n.text
            }
            return SdsScannerInfo(values,document.root.children)
        }
    }
}
