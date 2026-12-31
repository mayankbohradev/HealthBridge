import assert from 'node:assert/strict';
import {test} from 'node:test';
import {describe} from '../src/cards.mjs';

const fields = name => describe({name}).outputSchema.properties;
test('Health Connect nutrition contract includes optional readings in each unit',()=>{
  for(const k of ['fiber_g','sodium_mg']){
    for(const schema of [fields('get_meal_preview'),fields('log_nutrition').meal.properties,
        fields('get_daily_summary').nutrition.properties.totals.properties,fields('get_macro_trends').rows.items.properties,
        fields('get_weekly_summary').nutrition.properties.rows.items.properties]){
      assert.deepEqual(schema[k]?.type,['number','null']);
    }
  }
});
test('training status and covered minutes apply to the whole query',()=>{
  const f=fields('get_training_sessions');
  assert.equal(f.summary?.properties.status.type,'string');
  assert.ok(f.summary.properties.coveredMinutes);
  assert.ok(f.summary.properties.zoneLoad);
  assert.ok(f.rows.items.properties.coverageStatus);
});
