package com.wenking.samoyedmusic.feature.comments.remote

import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.navigation.asAccountPlaylistPlaybackEntries
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.feature.comments.*
import com.wenking.samoyedmusic.feature.entitydetail.remote.*
import com.wenking.samoyedmusic.feature.recent.*
import com.wenking.samoyedmusic.playback.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test

class IndependentR2Challenges {
    private val target=CommentsTarget(KugouBackend.STANDARD,CommentSongLocator.AlbumAudioId("123"),PlaybackQueueEntryId("challenge"))
    private val resource=CommentResourceRef("100",target.backend)
    private fun row(id:Int)=PlayerComment(CommentKey(resource,"$id"),CommentAuthor("u","name",null),"body",null,0,1)
    private fun reply(id:Int)=CommentReply(CommentKey(resource,"$id"),CommentAuthor("u","name",null),"body",null,0,null,null,null)
    private fun body(id:String,start:Int=1,count:Int=20)="""{"status":1,"err_code":0,"childrenid":"$id","cache_time":300,"count":100,"list":[${(start until start+count).joinToString(","){"""{"id":"$it","content":"body","reply_num":1}"""}}]}"""
    private class Wire(private val respond:(Request)->Pair<Int,String>):Call.Factory {
        override fun newCall(request:Request):Call {
            var cancelled=false
            var executed=false
            lateinit var call:Call
            call=java.lang.reflect.Proxy.newProxyInstance(Call::class.java.classLoader,arrayOf(Call::class.java)){_,method,args->
                when(method.name) {
                    "request" -> request
                    "execute" -> error("Synchronous transport unused")
                    "enqueue" -> {
                        executed=true
                        val (code,text)=respond(request)
                        (args!![0] as Callback).onResponse(call,Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture").body(text.toResponseBody()).build())
                        null
                    }
                    "cancel" -> {cancelled=true;null}
                    "isExecuted" -> executed
                    "isCanceled" -> cancelled
                    "timeout" -> Timeout.NONE
                    "clone" -> newCall(request)
                    "toString" -> "NoNetworkFixtureCall"
                    else -> null
                }
            } as Call
            return call
        }
    }

    @Test fun failedNewDiscoveryMustNotStrandCachedOldResourceAppend()=runBlocking {
        var discoveries=0
        val appendChildren=mutableListOf<String>()
        val wire=Wire { request ->
            val params=request.url.queryParameterNames.associateWith { name -> checkNotNull(request.url.queryParameter(name)) }
            println("WIRE ${request.url.encodedPath} p=${params["p"]} children=${params["childrenid"]}")
            when(request.url.encodedPath) {
                "/mcomment/v1/cmtlist" -> {discoveries++;200 to body(if(discoveries==1)"100" else "200")}
                "/mcomment/r/v1/rank/newest" -> 500 to "temporary failure"
                else -> {if(params["p"]=="2")appendChildren+=params.getValue("childrenid");200 to body(params.getValue("childrenid"),if(params["p"]=="2")21 else 1)}
            }
        }
        val repo=KugouSongCommentsRepository(KugouSongCommentsRemoteSource(KugouHttpClient(wire))){0L}
        val scope=CoroutineScope(Dispatchers.Unconfined+SupervisorJob())
        try {
            val owner=PlayerCommentsStateOwner(repo,scope)
            owner.acceptCurrentTarget(target)
            owner.selectSort(CommentSortMode.Latest)
            assertTrue(owner.state is PlayerCommentsState.Error)
            owner.selectSort(CommentSortMode.Hot)
            owner.append();owner.append()
            val state=owner.state as PlayerCommentsState.Content
            println("PIN_SPLIT resource=${state.page.resource} rows=${state.page.comments.size} end=${state.page.endReached} repeatedAppendWire=$appendChildren")
            assertFalse("cached resource100 must not be silently stranded while repeated p2 requests use pin200",state.page.comments.size==20 && !state.page.endReached && appendChildren==listOf("200","200"))
        } finally {scope.cancel()}
    }

    @Test fun normalRemotePinUsesOneDiscoveryForAppend()=runBlocking {
        var discovery=0
        val wire=Wire{r->val p=r.url.queryParameterNames.associateWith { name -> checkNotNull(r.url.queryParameter(name)) };if(r.url.encodedPath=="/mcomment/v1/cmtlist")discovery++;200 to body("100",if(p["p"]=="2")21 else 1)}
        val repo=KugouSongCommentsRepository(KugouSongCommentsRemoteSource(KugouHttpClient(wire)))
        repo.load(target,CommentSortMode.Hot,1,20)
        val page=(repo.load(target,CommentSortMode.Hot,2,20) as RemoteDataResult.Success).value
        assertEquals(1,discovery);assertEquals(20,page.comments.size);assertEquals(resource,page.resource)
    }

    @Test fun reverseFloorTtlRehydratesThenDedupesThirdPage()=runBlocking {
        var now=0L
        val source=object:KugouSongCommentsRepository.Source {
            override suspend fun load(t:CommentsTarget,s:CommentSortMode,p:Int,n:Int):RemoteDataResult<CommentsPage> = error("unused")
            override suspend fun loadReplies(t:CommentsTarget,r:CommentResourceRef,parent:String,p:Int,n:Int):RemoteDataResult<RepliesPage> {
                val ids=when(p){1->(1..20).toList();2->(21..40).toList();else->listOf(40)+(41..59).toList()}
                return RemoteDataResult.Success(RepliesPage(r,parent,ids.map(::reply),100,if(p==1)1 else 300,false))
            }
        }
        val repo=KugouSongCommentsRepository(source){now}
        repo.loadReplies(target,resource,"p",1,20);repo.loadReplies(target,resource,"p",2,20);now=2000
        repo.loadReplies(target,resource,"p",1,20);repo.loadReplies(target,resource,"p",2,20)
        val p=(repo.loadReplies(target,resource,"p",3,20) as RemoteDataResult.Success).value
        assertFalse(p.replies.any{it.key.providerCommentId=="40"});assertFalse(p.endReached)
    }

    @Test fun appendNetworkFailureRetryRetainsEarlierPages()=runBlocking {
        var failures=0
        val source=object:KugouSongCommentsRepository.Source {
            override suspend fun load(t:CommentsTarget,s:CommentSortMode,p:Int,n:Int):RemoteDataResult<CommentsPage> {
                if(p==2 && failures++==0)return RemoteDataResult.Failure(RemoteDataError.Network)
                return RemoteDataResult.Success(CommentsPage(resource,((p-1)*20+1..p*20).map(::row),100,300,false))
            }
            override suspend fun loadReplies(t:CommentsTarget,r:CommentResourceRef,parent:String,p:Int,n:Int):RemoteDataResult<RepliesPage> = error("unused")
        }
        val scope=CoroutineScope(Dispatchers.Unconfined+SupervisorJob())
        try {val owner=PlayerCommentsStateOwner(KugouSongCommentsRepository(source),scope);owner.acceptCurrentTarget(target);owner.append();assertEquals(20,(owner.state as PlayerCommentsState.AppendError).current.comments.size);owner.retry();assertEquals(40,(owner.state as PlayerCommentsState.Content).page.comments.size)}finally{scope.cancel()}
    }

    @Test fun childrenIdBoundaryAndMismatchRejectInvalidResources() {
        val parser=KugouSongCommentsResponseParser()
        for(id in listOf("0","-1","","garbage","9223372036854775808"))assertEquals("id=$id",RemoteDataResult.Failure(RemoteDataError.InvalidResponse),parser.parse(body(id),target.backend))
        assertTrue(parser.parse(body("9223372036854775807"),target.backend) is RemoteDataResult.Success)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse),parser.parse(body("200"),target.backend,resource))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse),parser.parse(body("100"),KugouBackend.LITE,resource))
    }

    private class MemoryFile:PlaybackHistoryStateFile {
        var text:String?=null
        override fun read()=text
        override fun write(payload:String){text=payload}
    }
    private fun historyResult(song:Song,withAlbum:Boolean=false):PlaybackHistoryWriteResult {
        var entry=listOf(song).asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD).single()
        if(withAlbum)entry=entry.copy(recentContext=PlaybackRecentContext(collection=AudioPlaybackCollectionContext(album=AudioPlaybackAlbumContext(RemoteCatalogRef(RemoteCatalogProvider.Kugou,RemoteCatalogEntityKind.Album,"77"),"Album"))))
        val command=requireNotNull(entry.toPlaybackHistoryCommandOrNull())
        if(withAlbum)assertTrue(command is PlaybackHistoryAudioCommand.SongWithCollections)
        val repository=AtomicFilePlaybackHistoryRepository(MemoryFile())
        val result=repository.recordAudio(command)
        println("HISTORY identity=${entry.remoteBinding?.nativeIdentity} command=${command.javaClass.simpleName} result=$result snapshot=${repository.snapshot()}")
        return result
    }
    @Test fun canonicalMixHistoryControlStillAdmitted() {
        val song=Song(RemoteCatalogRef(RemoteCatalogProvider.Kugou,RemoteCatalogEntityKind.Song,"456").canonicalId(),"0123456789abcdef0123456789abcdef","Track","Artist",null,null,180000,AudioQuality.Standard,PlaybackAccess.Free)
        assertFalse(historyResult(song,true) is PlaybackHistoryWriteResult.Rejected)
    }
    @Test fun artistTypedAlbumAudioPlaybackMustStillEnterRecentHistory() {
        val parsed=KugouArtistSongsResponseParser().parse("""{"status":1,"error_code":0,"data":{"total":1,"songs":[{"album_audio_id":960833630,"audio_id":650833611,"audio_name":"Track","author_name":"Artist","author_id":6539,"album_id":194920827,"authors":[{"base":{"author_id":6539,"author_name":"Artist"}}],"audio_info":{"hash":"0123456789abcdef0123456789abcdef","timelength":20000}}]}}""",100) as RemoteDataResult.Success
        assertFalse("valid Artist playback lost from history",historyResult(parsed.value.songs.single().song) is PlaybackHistoryWriteResult.Rejected)
    }
    @Test fun albumTypedAlbumAudioPlaybackMustStillEnterRecentHistory() {
        val parsed=KugouAlbumSongsResponseParser().parse("""{"status":1,"error_code":0,"data":{"total":1,"data":[{"base":{"album_audio_id":"123","audio_name":"Track","author_name":"Artist"},"audio_info":{"hash":"0123456789abcdef0123456789abcdef","duration":180000}}]}}""",20) as RemoteDataResult.Success
        assertFalse("valid Album playback lost from history",historyResult(parsed.value.songs.single().song,true) is PlaybackHistoryWriteResult.Rejected)
    }
}
