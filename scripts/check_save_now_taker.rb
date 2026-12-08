# check_save_now_taker.rb - checks the preload's SAVE NOW taker (linux/pc_games/pokedaisy_companion.rb,
# PokeDaisyCompanion.take_request_tick) with stubs, against the core's Ruby names:
#   SusanooCompanionChannel.take_request               -> nil or [id, request, arg] (no arguments)
#   SusanooCompanionChannel.answer_request(id, code)   -> true / false
# Codes: 0 OK, -1 NOT_NOW, -2 UNSUPPORTED, -3 FAILED (the core answers -4 EXPIRED itself).
#
#   ruby scripts/check_save_now_taker.rb linux/pc_games/pokedaisy_companion.rb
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
module Input
  def self.trigger?(_button) = false
end

module SusanooCompanionChannel
  PROTOCOL = 1
  class << self
    attr_accessor :queue, :answers, :answer_result
    def protocol = PROTOCOL
    def publish(*) = true
    def take_action(*) = nil
    # The core's take: no arguments; the next request, marked taken, or nil.
    def take_request = @queue.shift
    def answer_request(id, code)
      (@answers ||= []) << [id, code]
      @answer_result.nil? ? true : @answer_result
    end
  end
  self.queue = []
  self.answers = []
end

# A field: Scene_Map on screen, nothing in the way (field_free? reads these).
class Scene_Map; end
class GameTempStub; end
$scene = Scene_Map.new
$game_temp = GameTempStub.new

load preload
P = PokeDaisyCompanion

# One tick with [request] queued (or nothing when nil); returns the answers the core got.
def tick_with(item)
  SusanooCompanionChannel.answers = []
  SusanooCompanionChannel.queue = item.nil? ? [] : [item]
  P.take_request_tick
  SusanooCompanionChannel.answers.dup
end

def save_answer(item = [7, 1, 0]) = tick_with(item).first

# Game.save present (v20 style)
module ::Game
  def self.save(*)
    r = $save_result
    r.respond_to?(:call) ? r.call : r
  end
end
$save_result = true
check "a SAVE the game completes answers 0 (OK)", save_answer == [7, 0]
$save_result = false
check "a SAVE the game refuses answers -3 (FAILED)", save_answer == [7, -3]
$save_result = -> { raise "disk full" }
check "a SAVE that raises answers -3, and nothing escapes", save_answer == [7, -3]
$save_result = true

# Off the field: answered at once with -1, not held
$scene = nil
check "off the field the SAVE answers -1 (NOT_NOW) at once", save_answer == [7, -1]
$scene = Scene_Map.new

# The request of another kind: -2
check "a request other than SAVE answers -2 (UNSUPPORTED)", tick_with([8, 9, 0]) == [[8, -2]]

# Nothing to take: no answer at all
check "no request (nil): nothing is answered", tick_with(nil) == []

# Malformed takes are ignored, never raised
check "an old-shape Hash take is ignored", tick_with({ id: 7, request: 1 }) == []
check "a short Array take is ignored", tick_with([7, 1]) == []
check "a take that isn't an Array is ignored", tick_with("7") == []

# The core refuses the answer (false): the game goes on
SusanooCompanionChannel.answer_result = false
check "answer_request returning false doesn't raise", save_answer == [7, 0]
SusanooCompanionChannel.answer_result = nil

# No save routine in this game: -2
Object.send(:remove_const, :Game) if defined?(::Game)
check "no save routine answers -2 (UNSUPPORTED)", save_answer == [7, -2]

# pbSave (older engines)
def pbSave(*) = $pb_result
$pb_result = true
check "an older engine's pbSave that saves answers 0", save_answer == [7, 0]
$pb_result = false
check "an older engine's pbSave that refuses answers -3", save_answer == [7, -3]

# A channel without take_request: nothing taken, nothing answered, nothing raised
SusanooCompanionChannel.singleton_class.send(:undef_method, :take_request)
SusanooCompanionChannel.answers = []
begin
  P.take_request_tick
  check "a channel without take_request is left alone", SusanooCompanionChannel.answers.empty?
rescue Exception => e
  check "a channel without take_request is left alone (raised #{e.class})", false
end

puts($fail.zero? ? "all request checks passed" : "#{$fail} request check(s) failed")
exit($fail.zero? ? 0 : 1)
