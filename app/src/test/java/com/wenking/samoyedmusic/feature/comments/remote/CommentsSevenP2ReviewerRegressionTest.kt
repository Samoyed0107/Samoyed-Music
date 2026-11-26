package com.wenking.samoyedmusic.feature.comments.remote
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.comments.*
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import kotlinx.coroutines.*
import com.wenking.samoyedmusic.core.navigation.asAccountPlaylistPlaybackEntries
import org.junit.Assert.*
import org.junit.Test
class CommentsSevenP2ReviewerRegressionTest {
 private val target=CommentsTarget(KugouBackend.LITE,CommentSongLocator.AlbumAudioId("123"),PlaybackQueueEntryId("review"))
 private val resource=CommentResourceRef("100",KugouBackend.LITE)
 private fun row(id:Int,r:CommentResourceRef=resource)=PlayerComment(CommentKey(r,"$id"),CommentAuthor("1","a",null),"body",null,0,2)
 private fun reply(id:Int)=CommentReply(CommentKey(resource,"$id"),CommentAuthor("1","a",null),"reply",null,0,null,null,null)
 private open inner class Source:KugouSongCommentsRepository.Source {
  override suspend fun load(target:CommentsTarget,sortMode:CommentSortMode,page:Int,pageSize:Int):RemoteDataResult<CommentsPage> = RemoteDataResult.Success(CommentsPage(resource,((page-1)*20+1..page*20).map{row(it)},100,if(page==1)300 else 1,false))
  override suspend fun loadReplies(target:CommentsTarget,resource:CommentResourceRef,parentCommentId:String,page:Int,pageSize:Int):RemoteDataResult<RepliesPage> = RemoteDataResult.Success(RepliesPage(resource,parentCommentId,((page-1)*20+1..page*20).map{reply(it)},100,if(page==1)300 else 1,false))
 }
 @Test fun topCachedFirstPageExpiredAppend()=runBlocking {
  var now=0L;val repo=KugouSongCommentsRepository(Source()){now};val scope=CoroutineScope(Dispatchers.Unconfined+SupervisorJob())
  try {val owner=PlayerCommentsStateOwner(repo,scope,nowMillis={now});owner.acceptCurrentTarget(target);owner.append();assertEquals(40,(owner.state as PlayerCommentsState.Content).page.comments.size)
   owner.selectSort(CommentSortMode.Latest);now=2000;owner.selectSort(CommentSortMode.Hot);owner.append()
   val p=(owner.state as PlayerCommentsState.Content).page;println("TOP_TTL rows=${p.comments.size}, end=${p.endReached}; expected40,false");assertEquals(40,p.comments.size)
  }finally{scope.cancel()}
 }
 @Test fun floorCachedFirstPageExpiredAppend()=runBlocking {
  var now=0L;val repo=KugouSongCommentsRepository(Source()){now};val scope=CoroutineScope(Dispatchers.Unconfined+SupervisorJob())
  try {val owner=PlayerCommentsStateOwner(repo,scope);owner.acceptCurrentTarget(target);val parent=(owner.state as PlayerCommentsState.Content).page.comments.first();owner.openReplies(parent);owner.appendReplies();assertEquals(40,(owner.repliesState as PlayerRepliesState.Content).page.replies.size)
   owner.closeReplies();now=2000;owner.openReplies(parent);owner.appendReplies();val p=(owner.repliesState as PlayerRepliesState.Content).page;println("FLOOR_TTL rows=${p.replies.size}, end=${p.endReached}; expected40,false");assertEquals(40,p.replies.size)
  }finally{scope.cancel()}
 }
 @Test fun cachedAppendPageMustRehydrateDedupe()=runBlocking {
  var now=0L;val source=object:Source(){override suspend fun load(target:CommentsTarget,sortMode:CommentSortMode,page:Int,pageSize:Int):RemoteDataResult<CommentsPage>{val ids=when(page){1->(1..20).toList();2->(21..40).toList();else->listOf(40)+(41..59).toList()};return RemoteDataResult.Success(CommentsPage(resource,ids.map{row(it)},100,if(page==1)1 else 300,false))}}
  val repo=KugouSongCommentsRepository(source){now};repo.load(target,CommentSortMode.Hot,1,20);repo.load(target,CommentSortMode.Hot,2,20);now=2000;repo.load(target,CommentSortMode.Hot,1,20);repo.load(target,CommentSortMode.Hot,2,20)
  val p=(repo.load(target,CommentSortMode.Hot,3,20) as RemoteDataResult.Success).value;println("REHYDRATE page3=${p.comments.map{it.key.providerCommentId}}");assertFalse(p.comments.any{it.key.providerCommentId=="40"})
 }
 @Test fun changedResourceCannotMergeIntoPreviousPage()=runBlocking {
  val source=object:Source(){override suspend fun load(target:CommentsTarget,sortMode:CommentSortMode,page:Int,pageSize:Int):RemoteDataResult<CommentsPage>{val r=CommentResourceRef(if(page==1)"100" else "200",target.backend);return RemoteDataResult.Success(CommentsPage(r,((page-1)*20+1..page*20).map{row(it,r)},100,300,false))}}
  val scope=CoroutineScope(Dispatchers.Unconfined+SupervisorJob());try{val owner=PlayerCommentsStateOwner(KugouSongCommentsRepository(source),scope);owner.acceptCurrentTarget(target);owner.append();val failure=owner.state as PlayerCommentsState.AppendError;println("RESOURCE_DRIFT visible=${failure.current.resource} error=${failure.error}");assertEquals(RemoteDataError.InvalidResponse,failure.error);assertTrue(failure.current.comments.all{it.key.resource==failure.current.resource})}finally{scope.cancel()}
 }
 @Test fun zeroChildrenidMustFailClosed(){val r=KugouSongCommentsResponseParser().parse("""{"status":1,"err_code":0,"childrenid":"0","list":[]}""",KugouBackend.LITE);println("ZERO_CHILD=$r");assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse),r)}
 @Test fun invalidTextChildrenidMustFailClosed(){val r=KugouSongCommentsResponseParser().parse("""{"status":1,"err_code":0,"childrenid":"garbage","list":[{"id":"1","content":"body"}]}""",KugouBackend.LITE);println("TEXT_CHILD=$r");assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse),r)}
 @Test fun backendAndRoleIsolationControl()=runBlocking {var calls=0;val source=object:Source(){override suspend fun load(target:CommentsTarget,sortMode:CommentSortMode,page:Int,pageSize:Int):RemoteDataResult<CommentsPage>{calls++;val r=CommentResourceRef("100",target.backend);return RemoteDataResult.Success(CommentsPage(r,listOf(row(1,r)),1,300,true))}};val repo=KugouSongCommentsRepository(source);repo.load(target,CommentSortMode.Hot,1,20);repo.load(target.copy(backend=KugouBackend.STANDARD),CommentSortMode.Hot,1,20);repo.load(target.copy(locator=CommentSongLocator.MixSongId("123")),CommentSortMode.Hot,1,20);assertEquals(3,calls)}
 @Test fun floorParentIsolationControl()=runBlocking {val repo=KugouSongCommentsRepository(Source());val a=(repo.loadReplies(target,resource,"1",1,20) as RemoteDataResult.Success).value;val b=(repo.loadReplies(target,resource,"2",1,20) as RemoteDataResult.Success).value;assertEquals(20,a.replies.size);assertEquals(20,b.replies.size);assertNotEquals(a.parentCommentId,b.parentCommentId)}
 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 @Test fun lateFloorAStillCannotOverwriteFloorB()=kotlinx.coroutines.test.runTest {
  val pending=mutableMapOf<String,kotlin.coroutines.Continuation<RemoteDataResult<RepliesPage>>>()
  val repo=object:CommentsRepository {
   override suspend fun load(target:CommentsTarget,sortMode:CommentSortMode,page:Int,pageSize:Int):RemoteDataResult<CommentsPage> = RemoteDataResult.Success(CommentsPage(resource,listOf(row(1),row(2)),2,300,true))
   override suspend fun loadReplies(target:CommentsTarget,resource:CommentResourceRef,parentCommentId:String,page:Int,pageSize:Int):RemoteDataResult<RepliesPage> = kotlin.coroutines.suspendCoroutine{pending[parentCommentId]=it}
  }
  val owner=PlayerCommentsStateOwner(repo,this);owner.acceptCurrentTarget(target);testScheduler.runCurrent();val parents=(owner.state as PlayerCommentsState.Content).page.comments
  owner.openReplies(parents[0]);testScheduler.runCurrent();owner.openReplies(parents[1]);testScheduler.runCurrent()
  pending.getValue("2").resumeWith(Result.success(RemoteDataResult.Success(RepliesPage(resource,"2",listOf(reply(22)),1,300,true))));testScheduler.runCurrent()
  pending.getValue("1").resumeWith(Result.success(RemoteDataResult.Success(RepliesPage(resource,"1",listOf(reply(11)),1,300,true))));testScheduler.runCurrent()
  assertEquals("2",(owner.repliesState as PlayerRepliesState.Content).thread.parentCommentId)
 }
 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 @Test fun lateHotAppendCannotOverwriteLatest()=kotlinx.coroutines.test.runTest {
  var pending:kotlin.coroutines.Continuation<RemoteDataResult<CommentsPage>>?=null
  val repo=object:CommentsRepository {
   override suspend fun load(target:CommentsTarget,sortMode:CommentSortMode,page:Int,pageSize:Int):RemoteDataResult<CommentsPage> {if(page==2)return kotlin.coroutines.suspendCoroutine{pending=it};return RemoteDataResult.Success(CommentsPage(resource,(1..20).map{row(it)},100,300,false))}
   override suspend fun loadReplies(target:CommentsTarget,resource:CommentResourceRef,parentCommentId:String,page:Int,pageSize:Int):RemoteDataResult<RepliesPage> = error("unused")
  }
  val owner=PlayerCommentsStateOwner(repo,this);owner.acceptCurrentTarget(target);testScheduler.runCurrent();owner.append();testScheduler.runCurrent();owner.selectSort(CommentSortMode.Latest);testScheduler.runCurrent()
  requireNotNull(pending).resumeWith(Result.success(RemoteDataResult.Success(CommentsPage(resource,(21..40).map{row(it)},100,300,false))));testScheduler.runCurrent()
  val state=owner.state as PlayerCommentsState.Content;assertEquals(CommentSortMode.Latest,state.sort);assertEquals(20,state.page.comments.size)
 }

 @Test fun realStandardAlbumProducerMustPreserveAlbumAudioRole(){
  val body="""{"status":1,"error_code":0,"data":{"total":1,"data":[{"base":{"album_audio_id":"123","audio_name":"album track","author_name":"artist"},"audio_info":{"hash":"0123456789abcdef0123456789abcdef","duration":180000}}]}}"""
  val parsed=com.wenking.samoyedmusic.feature.entitydetail.remote.KugouAlbumSongsResponseParser().parse(body,20)
  val song=(parsed as RemoteDataResult.Success).value.songs.single().song
  val entry=listOf(song).asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD).single()
  val resolved=requireNotNull(resolveCommentsTarget(entry));println("STANDARD_ALBUM raw album_audio_id=123; resolved=$resolved");assertEquals(CommentSongLocator.AlbumAudioId("123"),resolved.locator)
 }

}
