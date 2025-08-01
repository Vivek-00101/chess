package lila.ws

import com.github.blemale.scaffeine.{ Cache, Scaffeine }
import ipc.*

/**
 * Track which games are being shown on each TV channel
 */
object Tv:

  /* These 2 caches store ids of fast (bullet) and slow games that appeared on TV.
   * Players watching these games are notified whenever the relevant channel
   * switches to a new TV game. */

  private val fastCache: Cache[String, Boolean] = Scaffeine()
    .expireAfterWrite(20.seconds)
    .build[String, Boolean]()

  private val slowCache: Cache[String, Boolean] = Scaffeine()
    .expireAfterWrite(20.seconds)
    .build[String, Boolean]()

  def select(out: LilaOut.TvSelect): Unit =
    val cliMsg = ClientIn.tvSelect(out.data)
    List(fastCache, slowCache).foreach: in =>
      in.asMap().keys.foreach { gameId =>
        Bus.publish(_.room(RoomId(gameId)), cliMsg)
      }
    (if isFastSpeed(out.speed) then fastCache else slowCache).put(out.gameId.value, true)
    Bus.publish(_.tvChannels, cliMsg)

  def get(gameId: Game.Id): Option[String] =
    if fastCache.getIfPresent(gameId.value).exists(identity) then Some("fast")
    else if slowCache.getIfPresent(gameId.value).exists(identity) then Some("slow")
    else None
    
  private def isSpeedFast(speed: ipc.Speed): Boolean =
    speed.value == "bullet" || speed.value == "blitz"

  private def isFastSpeed(speed: chess.Speed): Boolean =
    speed == chess.Speed.Bullet || speed == chess.Speed.Blitz

  private inline def isNotNull[A](a: A) = a != null
