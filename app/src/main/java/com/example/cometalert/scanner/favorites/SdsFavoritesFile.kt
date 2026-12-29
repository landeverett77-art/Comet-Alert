package com.example.cometalert.scanner.favorites

import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class FavoritesRecord(val raw:ByteArray,val ending:ByteArray,val command:String,val fields:List<String>) {
    fun encode()=raw+ending
}
data class FavoritesDocument(val records:List<FavoritesRecord>) {
    fun encode()=records.flatMap{it.encode().asIterable()}.toByteArray()
}

/** Byte-preserving parser: tab positions, duplicate records, unknown commands and CRLF survive. */
object SdsFavoritesFile {
    private val ascii=Charset.forName("US-ASCII")
    fun parse(bytes:ByteArray):FavoritesDocument {
        val records=mutableListOf<FavoritesRecord>();var start=0;var i=0
        while(i<bytes.size){
            if(bytes[i]==10.toByte()||bytes[i]==13.toByte()){
                val raw=bytes.copyOfRange(start,i)
                val ending=if(bytes[i]==13.toByte()&&i+1<bytes.size&&bytes[i+1]==10.toByte())byteArrayOf(13,10) else byteArrayOf(bytes[i])
                records+=record(raw,ending);i+=ending.size;start=i
            }else i++
        }
        if(start<bytes.size)records+=record(bytes.copyOfRange(start,bytes.size),byteArrayOf())
        return FavoritesDocument(records)
    }
    private fun record(raw:ByteArray,ending:ByteArray):FavoritesRecord {
        require(raw.all{val b=it.toInt() and 255;b==9||b in 0x20..0x7e}){"Favorites data is not printable ASCII."}
        val fields=String(raw,ascii).split('\t')
        return FavoritesRecord(raw.copyOf(),ending.copyOf(),fields.firstOrNull().orEmpty(),fields.drop(1))
    }
    fun validateNameTag(value:String){require(value.length<=64&&value.all{it.code in 0x20..0x7e}){"Name tags must be at most 64 printable ASCII characters."}}
}

/** Local-copy transaction only; scanner mass-storage writes are intentionally not exposed here. */
class FavoritesLocalTransaction(private val target:File) {
    private val backup=File(target.parentFile,target.name+".comet-backup")
    fun commit(replacement:ByteArray) {
        require(target.exists()){"Existing source file required for snapshot backup."}
        Files.copy(target.toPath(),backup.toPath(),StandardCopyOption.REPLACE_EXISTING)
        val staging=File(target.parentFile,target.name+".comet-staging")
        try {
            staging.writeBytes(replacement)
            require(SdsFavoritesFile.parse(staging.readBytes()).encode().contentEquals(replacement)){"Staged file did not round-trip."}
            Files.move(staging.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
        }catch(t:Throwable){
            if(backup.exists())Files.copy(backup.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING)
            staging.delete();throw t
        }
    }
    fun backupFile()=backup
}

data class SdsGltRecord(val tag:String,val attributes:Map<String,String>)
data class SdsGltFavorites(val rootAttributes:Map<String,String>,val records:List<SdsGltRecord>,val rawXml:String)

/** GLT,FL XML is kept as ordered tag/attribute records, including unknown tags. */
object SdsGltFavoritesParser {
    fun parse(document:com.example.cometalert.scanner.protocol.SdsXmlDocument):SdsGltFavorites {
        require(document.command=="GLT" && document.root.name=="GLT") { "Expected GLT Favorites response." }
        val records=document.root.descendants("*")
        // Preserve all descendants in wire order; wildcard traversal is implemented locally.
        val all=mutableListOf<SdsGltRecord>()
        fun visit(node:com.example.cometalert.scanner.protocol.SdsXmlNode) {
            node.children.forEach { child -> all+=SdsGltRecord(child.name,child.attributes);visit(child) }
        }
        visit(document.root)
        return SdsGltFavorites(document.root.attributes,all,document.rawXml)
    }
}
