# ruby scripts/check_fusion_speedup.rb linux/pc_games/pokedaisy_companion.rb
# FAST FORWARD on a game with its own speed-up stages drives them through REQUEST_SPEEDUP (Infinite Fusion's Marin plugin).
module Graphics
  def self.update(*) = nil
  def self.frame_count = 0
end

module Input
  def self.trigger?(*) = false
end

module Susanoo
  def self.guest? = @guest
  def self.enter_guest = (@guest = true)
end

$PokemonSystem = Struct.new(:speedup).new(0) # the player's own choice: HOLD
SPEEDUP_STAGES = [1, 2, 3]

# The map is where the fast-forward may run; everything else keeps the game's pace.
class Scene_Map; end
$scene = Scene_Map.new

load ARGV.fetch(0)
run = ->(stage) { PokeDaisyCompanion.send(:speedup_code, stage) }

raise "no stages: #{run.(3)}" unless run.(3) == PokeDaisyCompanion::ANSWER_OK
raise 'stage 3 is not 3x' unless $GameSpeed == 2
raise 'the plugin only reads $GameSpeed in TOGGLE' unless $PokemonSystem.speedup == 1
raise "no stages 2: #{run.(2)}" unless run.(2) == PokeDaisyCompanion::ANSWER_OK
raise 'stage 2 is not 2x' unless $GameSpeed == 1
# Only the map runs fast (a skipped Graphics.update corrupts the guest elsewhere).
raise "map: #{run.(3)}" unless run.(3) == PokeDaisyCompanion::ANSWER_OK
raise 'the map runs the stage' unless $GameSpeed == 2 && $PokemonSystem.speedup == 1
$scene = Object.new
PokeDaisyCompanion.send(:apply_speedup)
raise 'anything but the map keeps the game at its pace' unless $GameSpeed == 0 && $PokemonSystem.speedup == 0
$scene = Scene_Map.new
$speedup_fast = nil
PokeDaisyCompanion.send(:apply_speedup)
raise 'the map gets it back' unless $GameSpeed == 2
$scene = nil
raise "back to 1x: #{run.(1)}" unless run.(1) == PokeDaisyCompanion::ANSWER_OK
raise 'the player’s own speed-up type did not come back' unless $PokemonSystem.speedup == 0
raise 'the stage did not reset' unless $GameSpeed == 0

# A game without the plugin's stages is not asked for them at all: the host keeps its own pacing (the snapshot has no
# "speedup" and applyFastForward uses the host's frames per refresh). Here: a one-stage "speed-up" is refused.
SPEEDUP_STAGES.replace([1])
raise "one stage: #{run.(3)}" unless run.(3) == PokeDaisyCompanion::ANSWER_UNSUPPORTED

puts 'ok: FAST FORWARD drives the game’s own stages and restores the player’s choice'
