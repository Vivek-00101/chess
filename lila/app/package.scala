package lila.app

export lila.core.lilaism.Lilaism.{ User as UserModel, Game as GameModel, *, given }
export lila.common.extensions.*
export lila.api.Context.{ *, given }

// App case class for module identification
case class App(name: String, version: String)
