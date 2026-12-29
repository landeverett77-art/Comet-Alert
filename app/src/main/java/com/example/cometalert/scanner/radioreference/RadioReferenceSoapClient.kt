package com.example.cometalert.scanner.radioreference

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.concurrent.TimeUnit

class RadioReferenceCredentials(val appKey:String,val username:String,val password:String) {
    init { require(appKey.isNotBlank()&&username.isNotBlank()&&password.isNotBlank()) }
    override fun toString() = "RadioReferenceCredentials([REDACTED])"
}
data class RadioReferenceSoapResponse(val statusCode:Int,val xml:String)

/** SOAP adapter requires an explicitly validated HTTPS endpoint; credentials are never logged. */
class RadioReferenceSoapClient(endpoint:String,private val credentials:RadioReferenceCredentials,
    private val client:OkHttpClient=OkHttpClient.Builder().connectTimeout(10,TimeUnit.SECONDS).readTimeout(30,TimeUnit.SECONDS).build()) {
    private val uri=URI(endpoint).also { require(it.scheme.equals("https",true)&&it.host!=null){"RadioReference requires a validated HTTPS endpoint."} }
    fun invoke(operation:String,version:String,bodyXml:String):RadioReferenceSoapResponse {
        require(operation.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,80}")))
        require(version=="latest"||version.toIntOrNull()!=null)
        val auth="<authInfo><appKey>"+escape(credentials.appKey)+"</appKey><username>"+escape(credentials.username)+"</username><password>"+escape(credentials.password)+"</password><version>"+escape(version)+"</version><style>doc</style></authInfo>"
        val envelope="<?xml version=\"1.0\" encoding=\"UTF-8\"?><soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body><"+operation+">"+auth+bodyXml+"</"+operation+"></soap:Body></soap:Envelope>"
        val request=Request.Builder().url(uri.toURL()).post(envelope.toRequestBody("text/xml; charset=utf-8".toMediaType())).header("SOAPAction",operation).build()
        client.newCall(request).execute().use { response ->
            val payload=response.body?.string().orEmpty()
            if(!response.isSuccessful)throw IllegalStateException("RadioReference SOAP returned HTTP "+response.code+".")
            return RadioReferenceSoapResponse(response.code,payload)
        }
    }
    private fun escape(value:String)=value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")
}
