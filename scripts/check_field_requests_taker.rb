# check_field_requests_taker.rb - checks the preload's field-request taker (linux/pc_games/pokedaisy_companion.rb,
# PokeDaisyCompanion.take_request_tick) for HEAL (2) and PC (3), with stubs, against the core's Ruby names:
#   SusanooCompanionChannel.take_request               -> nil or [id, request, arg] (no arguments)
#   SusanooCompanionChannel.answer_request(id, code)   -> true / false
# Codes: 0 OK, -1 NOT_NOW (off the field), -2 UNSUPPORTED (no routine), -3 FAILED (raised). SAVE is checked by
# scripts/check_save_now_taker.rb.
#
#   ruby scripts/check_field_requests_taker.rb linux/pc_games/pokedaisy_companion.rb
#   (no Ruby on PATH: nix shell nixpkgs#ruby -c ruby ...)
#
# Exit 0 when all pass. Plain Ruby, no game and no device.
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
# The engine's own stdout (System.puts is mkxp-z's; a refused request logs one line through it).
module System
  def self.puts(*) = nil
end

module Input
  def self.trigger?(_button) = false
end

module SusanooCompanionChannel
  PROTOCOL = 1
  class << self
    attr_accessor :queue, :answers, :log
    def protocol = PROTOCOL
    def publish(*) = true
    def take_action(*) = nil
    def take_request = @queue.shift
    def answer_request(id, code)
      (@answers ||= []) << [id, code]
      (@log ||= []) << [:answer, code]
      true
    end
  end
  self.queue = []
  self.answers = []
  self.log = []
end

class Scene_Map; end
class GameTempStub; end
$scene = Scene_Map.new
$game_temp = GameTempStub.new

load preload
P = PokeDaisyCompanion

def tick_with(item)
  SusanooCompanionChannel.answers = []
  SusanooCompanionChannel.queue = item.nil? ? [] : [item]
  P.take_request_tick
  SusanooCompanionChannel.answers.dup
end

def one(request) = tick_with([7, request, 0]).first

def reset_routines!
  Object.send(:remove_method, :pbHealAll) if Object.private_method_defined?(:pbHealAll) || Object.method_defined?(:pbHealAll)
end

# ---- HEAL ----
class PlayerV20
  attr_accessor :healed
  def heal_party = (@healed = (@healed || 0) + 1; $heal_result.nil? ? true : $heal_result)
end
$heal_result = nil
$player = PlayerV20.new
check "HEAL with $player.heal_party answers 0 (OK), and heals", one(2) == [7, 0] && $player.healed == 1
$heal_result = -> { raise "party error" }
$player.define_singleton_method(:heal_party) { raise "party error" }
check "HEAL whose heal raises answers -3 (FAILED), and nothing escapes", one(2) == [7, -3]
$player = nil
check "HEAL with no player and no routine answers -2 (UNSUPPORTED)", one(2) == [7, -2]

class TrainerOld
  def heal_party = $old_heal
end
$Trainer = TrainerOld.new
$old_heal = true
check "HEAL with $Trainer.heal_party (older engine) answers 0", one(2) == [7, 0]
$Trainer = nil
def pbHealAll = $pb_heal
$pb_heal = true
check "HEAL with pbHealAll (oldest) answers 0", one(2) == [7, 0]
$pb_heal = false
check "HEAL: a heal routine that returns without raising is OK (the heal's own return isn't a success flag)", one(2) == [7, 0]
reset_routines!

$player = PlayerV20.new
$scene = nil
check "HEAL off the field answers -1 (NOT_NOW), and runs nothing", one(2) == [7, -1] && $player.healed.nil?
$scene = Scene_Map.new

# ---- PC ----
# Driven through tick, as the game drives it (Graphics.update -> tick): a direct take_request_tick would skip the re-entry guard.
# The game's PC is a blocking scene: its own updates call Graphics.update, which calls the tick again. The nested tick must
# return at once, so a second queued request is not taken while the screen is up.
$pc_opened = 0
$pc_answers_before_open = nil
def pbPokeCenterPC
  $pc_opened += 1
  $pc_answers_before_open = SusanooCompanionChannel.answers.size
  Graphics.update # the scene's own update, re-entering the tick
  $pc_opened
end

SusanooCompanionChannel.answers = []
SusanooCompanionChannel.queue = [[20, 3, 0], [21, 2, 0]] # the PC, then a HEAL queued behind it
P.tick # as Graphics.update does: the game's own updates go through tick
check "PC opens the game's PC (pbPokeCenterPC) once", $pc_opened == 1
check "PC answers 0 before its screen opens (the answer is there first)", $pc_answers_before_open == 1
check "the answer to PC is 0 (OK)", SusanooCompanionChannel.answers == [[20, 0]]
check "the scene's updates didn't take the queued request (no re-entry)", SusanooCompanionChannel.queue.size == 1
check "the tick flag is cleared after the PC scene", P.instance_variable_get(:@ticking) == false
SusanooCompanionChannel.answers = []
P.tick # the next tick takes the HEAL that waited
check "the queued HEAL is taken on the next tick", SusanooCompanionChannel.answers.first == [21, 0] && SusanooCompanionChannel.queue.empty?

$pc_opened = 0
def pbPokeCenterPC = (raise "PC crash")
check "PC whose screen raises: 0 was already answered; the error is the game's own", one(3) == [7, 0]
Object.send(:remove_method, :pbPokeCenterPC)

def pbTrainerPC = ($trainer_pc_opened = true)
$trainer_pc_opened = false
check "PC with only pbTrainerPC (older engine) answers 0 and opens it", one(3) == [7, 0] && $trainer_pc_opened
Object.send(:remove_method, :pbTrainerPC)
check "PC with no PC routine answers -2 (UNSUPPORTED), opens nothing", one(3) == [7, -2]

def pbPokeCenterPC = (raise "must not open off the field")
$scene = nil
check "PC off the field answers -1 (NOT_NOW), opens nothing", one(3) == [7, -1]
$scene = Scene_Map.new
Object.send(:remove_method, :pbPokeCenterPC)

# ---- shape and codes ----
check "a request other than SAVE, HEAL, PC answers -2", tick_with([11, 9, 0]) == [[11, -2]]
check "a malformed take is ignored", tick_with({ id: 1, request: 2 }) == []
check "no request: nothing answered", tick_with(nil) == []

puts($fail.zero? ? "all field request checks passed" : "#{$fail} field request check(s) failed")
exit($fail.zero? ? 0 : 1)
