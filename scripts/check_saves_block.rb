# check_saves_block.rb - checks the preload's save capability block and the gate it shares with the field HUD
# (linux/pc_games/pokedaisy_companion.rb: PokeDaisyCompanion.field_block / save_block / save_how / save_file_name),
# with stubs: no game, no core, no device.
#
#   ruby scripts/check_saves_block.rb linux/pc_games/pokedaisy_companion.rb
#   (no Ruby on PATH: nix shell nixpkgs#ruby -c ruby scripts/check_saves_block.rb linux/pc_games/pokedaisy_companion.rb)
#
# What it pins, one word per reason the host's SAVES tab names (the snapshot's save.blocked):
#   "battle" / "menu" / "message" / "busy" / "scene" - the field isn't free (field_block)
#   "routine"                                      - this game has no save of its own (no Game.save, no pbSave)
#   nil                                            - the player may save now
# and that field_free? is exactly "field_block is nil", so the disabled line can't contradict the game's answer, and that
# the save block goes out in the channel's snapshot only (the mailbox's bytes stay as they were).
#
# Exit 0 when all pass.
preload = ARGV[0]
$fail = 0
def check(name, ok)
  puts(ok ? "ok   #{name}" : "FAIL #{name}")
  $fail += 1 unless ok
end

module Graphics
  class << self
    def frame_count = @n ||= 0
    def frame_rate = 60
    def update(*) = (@n = frame_count + 1)
  end
end
module Input
  def self.trigger?(_button) = false
end
module System
  def self.puts(*) = nil
end

module SusanooCompanionChannel
  PROTOCOL = 1
  class << self
    def protocol = PROTOCOL
    def publish(*) = true
    def take_action(*) = nil
    def take_request = nil
    def answer_request(_id, _code) = true
  end
end

# The field's own reads: the map's scene and its pause menu, the game's temp flags, the running event's check.
class Scene_Map
  def call_menu; end
end

class GameTempStub
  attr_accessor :in_battle, :menu_calling, :in_menu, :message_window_showing, :message_text,
                :transition_processing, :player_transferring
end
$scene = Scene_Map.new
$game_temp = GameTempStub.new
def pbMapInterpreterRunning? = false

load preload
P = PokeDaisyCompanion

# The two other engines' readers answer for no game here (the preload asks them first in the type table).
[PokeDaisyReborn, PokeDaisyClassic].each { |m| m.define_singleton_method(:on?) { false } } if defined?(PokeDaisyReborn)

# A game with the newer save routine (Essentials v20 and up).
module ::Game
  def self.save(*)
    r = $save_result
    r.respond_to?(:call) ? r.call : r
  end
end
$save_result = true

def blocked = P.save_block["blocked"]
def free? = P.field_free?

# --- a free field, with a save routine: the player may save -----------------------------------------------
check "a free field with Game.save: blocked is nil", blocked.nil?
check "a free field with Game.save: how is game", P.save_block["how"] == :game
check "no SaveData: no file named", P.save_block["file"].nil?
check "field_free? is true where blocked is nil", free? == true

# --- the game's own file name, a hint only ----------------------------------------------------------------
module ::SaveData
  FILE_PATH = "Data/File A.rxdata"
end
check "the file is SaveData::FILE_PATH's base name", P.save_block["file"] == "File A.rxdata"
Object.send(:remove_const, :SaveData)
check "SaveData gone: no file named", P.save_block["file"].nil?

# --- battle -----------------------------------------------------------------------------------------------
$game_temp.in_battle = true
check "in_battle alone: blocked is battle", blocked == "battle"
$game_temp.in_battle = false
P.instance_variable_set(:@battle, Object.new)
check "the battle object: blocked is battle", blocked == "battle"
check "a battle: field_free? is false", free? == false
P.instance_variable_set(:@battle, nil)

# --- the pause menu ---------------------------------------------------------------------------------------
P.map_menu = true
check "the pause menu: blocked is menu", blocked == "menu"
P.map_menu = false
$game_temp.menu_calling = true
check "menu_calling: blocked is menu", blocked == "menu"
$game_temp.menu_calling = false
$game_temp.in_menu = true
check "in_menu: blocked is menu", blocked == "menu"
$game_temp.in_menu = false
$game_temp.message_window_showing = true
check "message_window_showing: blocked is menu", blocked == "menu"
$game_temp.message_window_showing = false

# --- a message --------------------------------------------------------------------------------------------
P.instance_variable_set(:@message_depth, 1)
check "a message window up: blocked is message", blocked == "message"
P.instance_variable_set(:@message_depth, 0)
$game_temp.message_text = "Hello"
check "a message's text: blocked is message", blocked == "message"
$game_temp.message_text = nil

# --- busy: a fade, a warp, a running event, a forced move route -------------------------------------------
$game_temp.transition_processing = true
check "a transition: blocked is busy", blocked == "busy"
$game_temp.transition_processing = false
$game_temp.player_transferring = true
check "a warp: blocked is busy", blocked == "busy"
$game_temp.player_transferring = false
def pbMapInterpreterRunning? = true
check "a running map event: blocked is busy", blocked == "busy"
def pbMapInterpreterRunning? = false
$game_system = Object.new
class << $game_system
  def map_interpreter = self
  def running? = $interpreter_running
end
$interpreter_running = true
check "the script interpreter running: blocked is busy", blocked == "busy"
$interpreter_running = false
$game_player = Object.new
class << $game_player
  def move_route_forcing = $route_forcing
end
$route_forcing = true
check "a forced move route: blocked is busy", blocked == "busy"
$route_forcing = false
check "nothing in the way again: blocked is nil", blocked.nil?
check "field_free? true again where blocked is nil", free? == true

# --- off the map ------------------------------------------------------------------------------------------
saved_scene = $scene
$scene = Object.new
check "not on the map: blocked is scene", blocked == "scene"
check "not on the map: field_free? is false", free? == false
$scene = nil
check "no scene: blocked is scene", blocked == "scene"
$scene = saved_scene

# --- a game with no save of its own -----------------------------------------------------------------------
Object.send(:remove_const, :Game)
check "no Game.save and no pbSave: blocked is routine", blocked == "routine"
check "no save of its own: how is nil", P.save_block["how"].nil?
check "no save of its own: field_free? is still true", free? == true

# pbSave (older engines)
def pbSave(*) = $pb_result
$pb_result = true
check "an older engine's pbSave: how is pb", P.save_block["how"] == :pb
check "an older engine with pbSave: blocked is nil", blocked.nil?
$pb_result = false

# --- the block goes out in the channel's snapshot only ----------------------------------------------------
check "the mailbox's snapshot has no save block (its bytes stay as they were)", !P.snapshot(false).key?("save")
snapshot = P.snapshot(true)
check "the channel's snapshot carries the save block", snapshot["save"].is_a?(Hash)
check "the channel's save block is the one save_block gives", snapshot["save"]["blocked"] == blocked
check "the channel's snapshot still has the field's answer", snapshot["field"] == free?
# The reason, the routine and the file are plain; the load block beside them (its slots, its answer) is its own hash.
check "the save block names why, how and the file", snapshot["save"].keys.sort == %w[blocked file how load]
check "the save block's own values are plain", %w[blocked how file].all? { |k| !snapshot["save"][k].is_a?(Array) && !snapshot["save"][k].is_a?(Hash) }
check "the load block carries the API and the slots it offers", snapshot["save"]["load"].keys.sort == %w[api continue slots]

puts($fail.zero? ? "all saves-block checks passed" : "#{$fail} saves-block check(s) failed")
exit($fail.zero? ? 0 : 1)
